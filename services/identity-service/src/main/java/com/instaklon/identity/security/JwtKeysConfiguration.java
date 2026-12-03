package com.instaklon.identity.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

@Configuration
public class JwtKeysConfiguration {

	private static final Logger log = LoggerFactory.getLogger(JwtKeysConfiguration.class);

	@Bean
	public JwtKeys jwtKeys(@Value("${jwt.private-key:}") String privateKey,
			@Value("${jwt.private-key-file:}") String privateKeyFile,
			@Value("${jwt.key-id:}") String keyId,
			@Value("${jwt.previous-public-keys:}") String previousPublicKeys,
			@Value("${jwt.previous-public-keys-file:}") String previousPublicKeysFile) {
		String previous = previousPublicKeys.isBlank() ? read(previousPublicKeysFile) : previousPublicKeys;
		String pem = privateKey.isBlank() ? read(privateKeyFile) : privateKey;
		if (pem.isBlank()) {
			JwtKeys generated = JwtKeys.generate(keyId, JwtKeys.fromPublicPem(previous));
			log.warn("No JWT private key configured (INSTAKLON_JWT_PRIVATE_KEY or INSTAKLON_JWT_PRIVATE_KEY_FILE): "
					+ "generated an in-memory key (kid {}). Access tokens stop working when this process restarts. "
					+ "Do not run like this in production.", generated.kid());
			return generated;
		}
		return JwtKeys.fromPem(pem, keyId, previous);
	}

	private static String read(String file) {
		if (file.isBlank()) {
			return "";
		}
		try {
			return Files.readString(Path.of(file));
		}
		catch (IOException e) {
			throw new UncheckedIOException("cannot read " + file, e);
		}
	}

}
