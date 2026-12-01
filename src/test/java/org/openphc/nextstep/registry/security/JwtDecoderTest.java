package org.openphc.nextstep.registry.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Instant;
import java.util.Date;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

/** The rules from OPHC-185 that every service applies to user-service's access tokens. */
class JwtDecoderTest {

    static final String ISSUER = "https://nextstep.openphc.org/user-service";
    static final ECKey KEY = generate("k1");
    static final JwtDecoder DECODER = SecurityConfig.decoder(new ImmutableJWKSet<>(new JWKSet(KEY.toPublicJWK())), ISSUER, "nextstep");

    @Test
    void aTokenFromUserServiceIsAccepted() throws Exception {
        assertThat(DECODER.decode(es256(KEY, claims(ISSUER, "nextstep", 900))).getSubject()).isEqualTo("user-1");
    }

    @Test
    void wrongAudienceWrongIssuerExpiredOrUnknownKeyAreRejected() throws Exception {
        for (String token : new String[] {
                es256(KEY, claims(ISSUER, "another-app", 900)),
                es256(KEY, claims("https://evil.example", "nextstep", 900)),
                es256(KEY, claims(ISSUER, "nextstep", -120)),
                es256(generate("k1"), claims(ISSUER, "nextstep", 900))}) {
            assertThatThrownBy(() -> DECODER.decode(token)).isInstanceOf(JwtException.class);
        }
    }

    @Test
    void aTokenWithoutExpiryIsRejected() throws Exception {
        JWTClaimsSet noExp = new JWTClaimsSet.Builder().issuer(ISSUER).audience("nextstep").subject("user-1").build();

        assertThatThrownBy(() -> DECODER.decode(es256(KEY, noExp))).isInstanceOf(JwtException.class);
    }

    @Test
    void anHs256TokenIsRejectedEvenIfItsClaimsAreRight() throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims(ISSUER, "nextstep", 900));
        jwt.sign(new MACSigner(new byte[32]));

        assertThatThrownBy(() -> DECODER.decode(jwt.serialize())).isInstanceOf(JwtException.class);
    }

    private static JWTClaimsSet claims(String issuer, String audience, int secondsLeft) {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder().issuer(issuer).audience(audience).subject("user-1")
                .issueTime(Date.from(now.minusSeconds(1000))).expirationTime(Date.from(now.plusSeconds(secondsLeft))).build();
    }

    private static String es256(ECKey key, JWTClaimsSet claims) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(key.getKeyID()).build(), claims);
        jwt.sign(new ECDSASigner(key));
        return jwt.serialize();
    }

    private static ECKey generate(String kid) {
        try {
            return new ECKeyGenerator(Curve.P_256).keyID(kid).generate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
