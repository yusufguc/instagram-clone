package com.instaklon.common.security;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The monolith and identity-service sign with ONE key and must publish it identically (ADR-0017 K3, step 4a): the same PEM has
 * to give the same {@code kid} (the RFC 7638 thumbprint, as no kid is configured) and the same key set entry, so a token signed
 * by either is verified by every service through either key set. The expected values below are the same constants in the twin
 * test of the other service ({@code identity-service}); the thumbprint was computed outside this code, from the key itself.
 */
class SharedSigningKeyTest {

	/** A key made only for this test; it signs nothing real. */
	static final String PEM =
			"-----BEGIN PRIVATE KEY-----\n" +
			"MIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSjAgEAAoIBAQC0c49n8SSSTv0V\n" +
			"/UCDPm86TTIY9OXvW72AuxvPJPhlk+QeneNSimbrJwFr2ejWdrmFumtOW0+NIxA0\n" +
			"ZVXdmQmJjKYH0C2WzlX+neW+BwVPJcSS2Bfn+9N91uePCxRsTdN722PJT695cc5u\n" +
			"fC1gI83G+fH/BmzKlRAf5RFi8RdScXTlQyhJDgfp4O7Tk8ZZbU/5ZCCRc51ijgvI\n" +
			"PMwyEJ7hN4RHF7eReEhyWO52MfDIsWpcKcOa52Byiy9d5T1kfwvq8PGTAjpgN/Wz\n" +
			"cEgVMGCAatLZqcYs+KVl2Q4iQX2s0qpfR9XyCnrCgsC6rrYJYlRi51PV/pZ7gkHn\n" +
			"FHs2I5QTAgMBAAECggEAECSydKMPGYO1go0Yg2VHgBi93ZuzIlm7t1OF5l8xVa0I\n" +
			"YHDRkGXPVUQ1DVf+S4ltiXgm92iV0lOLtJRIPT3eq46In/RQz8f/y3qGvhxUrkL7\n" +
			"tgNdCCTwQ7bBGnvsRNAlllQHNlBJq3yx8hJr4MjzNNTRgHYrr2fsfF360zYsVvSm\n" +
			"8mnuTaKYxaPvjQXRDd4JCmaEfiZO/q2VtvZHRPtX9ss6n8BXfFiKlH7Sg/jqDe9Z\n" +
			"nE9FXI93ROrK54BdGC5NbaUWYGAVc1uh3vRMrbQp0PIseb2kSJK/glA5npqKa0pS\n" +
			"VRd1WMIH4YQa5LQ0cXjxzJxUUqK2yw6zsvHHgjZMsQKBgQDjo3T+rO6OdoKKxTe5\n" +
			"421YvT3aIuHoBz/OJbcMyRedPJvRMP/77mcLkHRmLhTmdQsnQBHfXU1749jpDavk\n" +
			"H9uPqWiGpmVY/Advv7uZJEiKthTNF2pZ+otB2Zq6B3mPP0yEvRINDJe1iObXZKRZ\n" +
			"iE5V54j6AJHph9ixKVGxEWhROwKBgQDK7xFquzdA2ipsORcZtG9bEx/+Aik3Cc3P\n" +
			"DfqgDFXWdCIT+g/oJNWj4iMaFWazIxPr4nZk4ZDRdaymXE6ha5zowzEAihZna2Py\n" +
			"9FpyVfNAlj7n8LNkalvreFguKxqsSObKiIBX13Wf0zfnYSugak/533vTqCTJV9lM\n" +
			"50OfDD6bCQKBgQDX5to6Ci6gdApQL8kwx2GYfrRBRkBY3zdHAEJjH/8DpM5sVDsV\n" +
			"6QFW2IVtvFsaUPxpF71bypSI4ouCTvMvBIAr+5Ml0n/hK/ippoH5N46N8TA9bO3z\n" +
			"tUuLAyZbNme202RxqRmLwtvI07WNqOiv+jXCCD3ET/IUOkHtlbDjbg0wrQKBgDhm\n" +
			"NOr62SJW/89QFpF4SjJ/oDaSFy5KtT5EXlE43GpboFT4/I7CHfYMFUFcjUxgBVtb\n" +
			"dxgWcI8mKzOZF+lY5STzipzhw9Q+TmrpanG4XYCnwRfpF5Ji1OUebzN1m1YidLH5\n" +
			"OeIv6Wrf4vuVT/CnW07Qw7NRWdfzaFstMufzGTsxAoGAKghh4aBxFF1Os/7jVmg3\n" +
			"3rm9osrZ7D90Rf5vbBPf97GvVcavIRkQ1WCSGUPrl/8I1ct/jcEuYCO3fOZTP7Ke\n" +
			"4orAHUwEmaMWFo0qVI+xTu2Dqp4EO93m11bXdr3aC8R3MQybK+hGBEG4e8ufAAf5\n" +
			"oXAnGuHkLDJQl9qZcz7pMbw=\n" +
			"-----END PRIVATE KEY-----\n";

	static final String KID = "VAyVuZpVtq4c-V8DtjHmerLz1uJi1lZN5BfdTQidpg0";
	static final String N = "tHOPZ_Ekkk79Ff1Agz5vOk0yGPTl71u9gLsbzyT4ZZPkHp3jUopm6ycBa9no1na5hbprTltPjSMQNGVV3ZkJiYymB9Atls5V_p3lvgcFTyXEktgX5_vTfdbnjwsUbE3Te9tjyU-veXHObnwtYCPNxvnx_wZsypUQH-URYvEXUnF05UMoSQ4H6eDu05PGWW1P-WQgkXOdYo4LyDzMMhCe4TeERxe3kXhIcljudjHwyLFqXCnDmudgcosvXeU9ZH8L6vDxkwI6YDf1s3BIFTBggGrS2anGLPilZdkOIkF9rNKqX0fV8gp6woLAuq62CWJUYudT1f6We4JB5xR7NiOUEw";
	static final String E = "AQAB";

	@Test
	void theSamePemGivesTheKidAndTheKeySetEntryThatBothServicesAgreeOn() {
		JwtKeys keys = JwtKeys.fromPem(PEM, "", "");

		assertThat(keys.kid()).isEqualTo(KID);
		assertThat(keys.jwks()).isEqualTo(Map.of("keys", List.of(Map.of("kty", "RSA", "use", "sig", "alg", "RS256", "kid", KID, "n", N, "e", E))));
	}

	@Test
	void theKeyFileThatComposeMountsIsReadTheSameWayAsThePemContent(@org.junit.jupiter.api.io.TempDir Path dir) throws IOException {
		Path file = dir.resolve("jwt-private.pem");
		Files.writeString(file, PEM);

		JwtKeys fromFile = new JwtKeysConfiguration().jwtKeys("", file.toString(), "", "", "");

		assertThat(fromFile.kid()).isEqualTo(KID);
		assertThat(fromFile.jwks()).isEqualTo(JwtKeys.fromPem(PEM, "", "").jwks());
	}

}
