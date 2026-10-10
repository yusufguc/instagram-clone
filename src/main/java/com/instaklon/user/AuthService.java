package com.instaklon.user;

import com.instaklon.common.ConflictException;
import com.instaklon.common.security.JwtService;
import com.instaklon.common.security.UserPrincipal;
import com.instaklon.user.dto.LoginRequest;
import com.instaklon.user.dto.RegisterRequest;
import org.springframework.beans.factory.annotation.Value;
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

	private final UserRepository userRepository;
	private final RefreshTokenRepository refreshTokenRepository;
	private final PasswordEncoder passwordEncoder;
	private final JwtService jwtService;
	private final AuthenticationManager authenticationManager;
	private final long refreshExpirationMs;

	public AuthService(UserRepository userRepository,
			RefreshTokenRepository refreshTokenRepository,
			PasswordEncoder passwordEncoder,
			JwtService jwtService,
			AuthenticationManager authenticationManager,
			@Value("${jwt.refresh-expiration-ms}") long refreshExpirationMs) {
		this.userRepository = userRepository;
		this.refreshTokenRepository = refreshTokenRepository;
		this.passwordEncoder = passwordEncoder;
		this.jwtService = jwtService;
		this.authenticationManager = authenticationManager;
		this.refreshExpirationMs = refreshExpirationMs;
	}

	@Transactional
	public AuthResult register(RegisterRequest request) {
		if (userRepository.existsByEmail(request.email())) {
			throw new ConflictException("email already registered: " + request.email());
		}

		User user = User.builder()
				.username(request.username())
				.email(request.email())
				.passwordHash(passwordEncoder.encode(request.password()))
				.build();
		userRepository.save(user);

		return buildAuthResult(user);
	}

	@Transactional
	public AuthResult login(LoginRequest request) {
		authenticationManager.authenticate(
				new UsernamePasswordAuthenticationToken(request.email(), request.password()));

		User user = userRepository.findByEmail(request.email())
				.orElseThrow(() -> new BadCredentialsException("invalid credentials"));

		return buildAuthResult(user);
	}

	@Transactional
	public AuthResult refresh(String refreshToken) {
		RefreshToken stored = refreshTokenRepository.findByToken(refreshToken)
				.orElseThrow(() -> new BadCredentialsException("invalid refresh token"));

		if (stored.isRevoked() || stored.getExpiresAt().isBefore(Instant.now())) {
			throw new BadCredentialsException("invalid refresh token");
		}

		stored.setRevoked(true);
		return buildAuthResult(stored.getUser());
	}

	@Transactional
	public void logout(String refreshToken) {
		refreshTokenRepository.findByToken(refreshToken)
				.ifPresent(stored -> stored.setRevoked(true));
	}

	private AuthResult buildAuthResult(User user) {
		String accessToken = jwtService.generateToken(new UserPrincipal(user));
		String refreshToken = createRefreshToken(user);
		return new AuthResult(accessToken, refreshToken, user.getId(), user.getUsername());
	}

	private String createRefreshToken(User user) {
		RefreshToken refreshToken = RefreshToken.builder()
				.token(UUID.randomUUID().toString())
				.user(user)
				.expiresAt(Instant.now().plus(Duration.ofMillis(refreshExpirationMs)))
				.revoked(false)
				.build();
		refreshTokenRepository.save(refreshToken);
		return refreshToken.getToken();
	}

}
