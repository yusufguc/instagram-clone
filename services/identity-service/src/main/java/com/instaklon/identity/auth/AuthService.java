package com.instaklon.identity.auth;

import com.instaklon.identity.common.ConflictException;
import com.instaklon.identity.security.JwtService;
import com.instaklon.identity.security.UserPrincipal;
import com.instaklon.identity.user.User;
import com.instaklon.identity.user.UserRepository;
import com.instaklon.events.Topics;
import com.instaklon.events.user.UserEvent;
import com.instaklon.outbox.OutboxPublisher;
import com.instaklon.identity.auth.dto.LoginRequest;
import com.instaklon.identity.auth.dto.RegisterRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Service
public class AuthService {

	private static final Logger log = LoggerFactory.getLogger(AuthService.class);

	private final UserRepository userRepository;
	private final RefreshTokenRepository refreshTokenRepository;
	private final PasswordEncoder passwordEncoder;
	private final JwtService jwtService;
	private final AuthenticationManager authenticationManager;
	private final long refreshExpirationMs;
	private final Duration refreshGrace;
	private final RefreshTokenCodec refreshTokenCodec;
	private final OutboxPublisher outbox;

	public AuthService(UserRepository userRepository,
			RefreshTokenRepository refreshTokenRepository,
			PasswordEncoder passwordEncoder,
			JwtService jwtService,
			AuthenticationManager authenticationManager,
			@Value("${jwt.refresh-expiration-ms}") long refreshExpirationMs,
			@Value("${jwt.refresh-grace-ms}") long refreshGraceMs,
			RefreshTokenCodec refreshTokenCodec,
			OutboxPublisher outbox) {
		this.userRepository = userRepository;
		this.refreshTokenRepository = refreshTokenRepository;
		this.passwordEncoder = passwordEncoder;
		this.jwtService = jwtService;
		this.authenticationManager = authenticationManager;
		this.refreshExpirationMs = refreshExpirationMs;
		this.refreshGrace = Duration.ofMillis(refreshGraceMs);
		this.refreshTokenCodec = refreshTokenCodec;
		this.outbox = outbox;
	}

	@Transactional
	public AuthResult register(RegisterRequest request) {
		String email = normalised(request.email());
		if (userRepository.existsByEmail(email)) {
			throw new ConflictException("email already registered: " + email);
		}

		if (userRepository.existsByUsername(request.username())) {
			throw new ConflictException("username already taken: " + request.username());
		}

		User user = User.builder()
				.username(request.username())
				.email(email)
				.passwordHash(passwordEncoder.encode(request.password()))
				.build();
		try {
			userRepository.save(user);
		}
		catch (DataIntegrityViolationException e) {
			// Two registrations can pass the checks above together; the unique constraint then refuses the second. Only
			// those two constraints mean "taken" (anything else stays the error it is). The exception ends the transaction,
			// so no user and no user-events row is left.
			throw taken(e, request.username(), email).orElseThrow(() -> e);
		}
		// Same transaction as the insert: the user exists if and only if the event does (ADR-0013). Key = user id, so the
		// compacted topic keeps the latest state per user. A username cannot be changed today, so this is the only place.
		outbox.publish(Topics.USER_EVENTS, user.getId().toString(), new UserEvent(user.getId(), user.getUsername()));

		return buildAuthResult(user);
	}

	private static java.util.Optional<ConflictException> taken(DataIntegrityViolationException e, String username, String email) {
		for (Throwable cause = e; cause != null; cause = cause.getCause()) {
			if (cause instanceof org.hibernate.exception.ConstraintViolationException violation && violation.getConstraintName() != null) {
				String constraint = violation.getConstraintName().toLowerCase(java.util.Locale.ROOT);
				if (constraint.contains("users_username_key") || constraint.contains("users_username_lower_key")) {
					return java.util.Optional.of(new ConflictException("username already taken: " + username));
				}
				if (constraint.contains("users_email_key") || constraint.contains("users_email_lower_key")) {
					return java.util.Optional.of(new ConflictException("email already registered: " + email));
				}
			}
		}
		return java.util.Optional.empty();
	}

	// An address is the same address whatever its case or stray spaces, so it is stored and looked up in one form.
	private static String normalised(String email) {
		return email.trim().toLowerCase(java.util.Locale.ROOT);
	}

	@Transactional
	public AuthResult login(LoginRequest request) {
		String email = normalised(request.email());
		authenticationManager.authenticate(
				new UsernamePasswordAuthenticationToken(email, request.password()));

		User user = userRepository.findByEmail(email)
				.orElseThrow(() -> new BadCredentialsException("invalid credentials"));

		return buildAuthResult(user);
	}

	/**
	 * Exchanges a refresh token for a new access token and a new refresh token (rotation).
	 *
	 * The reply can be lost on its way to the browser, which then still holds the old token. So for a short
	 * grace period after a rotation, the old token is answered again with the SAME new refresh token that was
	 * already issued (plus a fresh access token) instead of being refused, which would sign the user out. That
	 * only holds while the new token is itself still alive: after a logout, or once the chain has moved on, an
	 * old token is dead. The row is locked, so two requests with the same token at once end up sharing one new
	 * token rather than creating two.
	 *
	 * A rotated token presented when it is not such a retry (after the grace period, or because the chain has
	 * already moved past its replacement) cannot be a lost reply: either a copy of it was stolen or the browser
	 * is badly out of step. Either way the session is ended for everyone holding any token of the
	 * chain, so a thief cannot keep it alive by staying a step ahead. That revocation must survive the refusal,
	 * hence no rollback on the exception.
	 */
	@Transactional(noRollbackFor = BadCredentialsException.class)
	public AuthResult refresh(String refreshToken) {
		RefreshToken stored = findByToken(refreshToken)
				.orElseThrow(() -> new BadCredentialsException("invalid refresh token"));
		Instant now = Instant.now();
		if (stored.getExpiresAt().isBefore(now)) {
			throw new BadCredentialsException("invalid refresh token");
		}

		if (!stored.isRevoked()) {
			stored.setRevoked(true);
			stored.setRotatedAt(now);
			RefreshToken replacement = newRefreshToken(stored.getUser());
			stored.setReplacedBy(replacement);
			return new AuthResult(accessTokenFor(stored.getUser()), tokenOf(replacement), stored.getUser().getId(),
					stored.getUser().getUsername());
		}

		RefreshToken replacement = stored.getReplacedBy();
		boolean retryOfALostReply = stored.getRotatedAt() != null
				&& now.isBefore(stored.getRotatedAt().plus(refreshGrace))
				&& replacement != null
				&& !replacement.isRevoked()
				&& replacement.getExpiresAt().isAfter(now);
		if (!retryOfALostReply) {
			// A token that was rotated and is not a retry of a lost reply is reuse, inside the grace period or after it.
			// Inside it, a thief can rotate twice (T1 to T2 to T3) and leave the victim's T1 looking like a plain
			// refusal while T3 stays alive; so the whole chain goes. A token revoked by logout was never rotated.
			if (stored.getRotatedAt() != null) {
				revokeChain(stored);
				log.warn("rotated refresh token reused and not a retry of a lost reply, session revoked: userId={}",
						stored.getUser().getId());
			}
			throw new BadCredentialsException("invalid refresh token");
		}
		return new AuthResult(accessTokenFor(stored.getUser()), tokenOf(replacement), stored.getUser().getId(),
				stored.getUser().getUsername());
	}

	/** Ends the session: this token and every token it was rotated into, so a retry cannot bring it back. */
	@Transactional
	public void logout(String refreshToken) {
		findByToken(refreshToken).ifPresent(this::revokeChain);
	}

	private void revokeChain(RefreshToken from) {
		for (RefreshToken token = from; token != null; token = token.getReplacedBy()) {
			token.setRevoked(true);
		}
	}

	// The token must be the one built for that very row: a proof that is right for another row, or for the
	// stored nonce under another secret, finds nothing.
	private java.util.Optional<RefreshToken> findByToken(String token) {
		return refreshTokenCodec.claimedId(token).stream().boxed().findFirst()
				.flatMap(refreshTokenRepository::findByIdForUpdate)
				.filter(row -> refreshTokenCodec.matches(token, row.getId(), row.getNonce()));
	}

	private String tokenOf(RefreshToken row) {
		return refreshTokenCodec.issue(row.getId(), row.getNonce());
	}

	private AuthResult buildAuthResult(User user) {
		return new AuthResult(accessTokenFor(user), tokenOf(newRefreshToken(user)), user.getId(), user.getUsername());
	}

	private String accessTokenFor(User user) {
		return jwtService.generateToken(new UserPrincipal(user));
	}

	private RefreshToken newRefreshToken(User user) {
		return refreshTokenRepository.save(RefreshToken.builder()
				.nonce(refreshTokenCodec.newNonce())
				.user(user)
				.expiresAt(Instant.now().plus(Duration.ofMillis(refreshExpirationMs)))
				.revoked(false)
				.build());
	}

}
