/*
 *     Licensed to the Apache Software Foundation (ASF) under one or more
 *     contributor license agreements.  See the NOTICE file distributed with
 *     this work for additional information regarding copyright ownership.
 *     The ASF licenses this file to You under the Apache License, Version 2.0
 *     (the "License"); you may not use this file except in compliance with
 *     the License.  You may obtain a copy of the License at
 *
 *        http://www.apache.org/licenses/LICENSE-2.0
 *
 *     Unless required by applicable law or agreed to in writing, software
 *     distributed under the License is distributed on an "AS IS" BASIS,
 *     WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *     See the License for the specific language governing permissions and
 *     limitations under the License.
 */
package org.apache.tomee.microprofile.jwt;

import org.apache.tomee.microprofile.jwt.config.JWTAuthConfiguration;
import org.jose4j.jwa.AlgorithmConstraints;
import org.jose4j.jwk.EcJwkGenerator;
import org.jose4j.jwk.PublicJsonWebKey;
import org.jose4j.jwk.RsaJwkGenerator;
import org.jose4j.jws.AlgorithmIdentifiers;
import org.jose4j.jws.JsonWebSignature;
import org.jose4j.jwt.JwtClaims;
import org.jose4j.keys.EllipticCurves;
import org.jose4j.keys.HmacKey;
import org.junit.BeforeClass;
import org.junit.Test;

import java.security.Key;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

/**
 * Without mp.jwt.verify.publickey.algorithm both RS256 and ES256 have to be accepted, see MicroProfile JWT 2.2.
 */
public class MixedKeysSignatureAlgorithmTest {

    private static final String RS256 = AlgorithmIdentifiers.RSA_USING_SHA256;
    private static final String ES256 = AlgorithmIdentifiers.ECDSA_USING_P256_CURVE_AND_SHA256;

    private static PublicJsonWebKey rsa;
    private static PublicJsonWebKey ec;

    @BeforeClass
    public static void generateKeys() throws Exception {
        rsa = RsaJwkGenerator.generateJwk(2048);
        ec = EcJwkGenerator.generateJwk(EllipticCurves.P256);
    }

    @Test
    public void bothAlgorithmsAreAcceptedByDefault() throws Exception {
        assertAccepted(sign(rsa.getPrivateKey(), RS256, "rskey"), null);
        assertAccepted(sign(ec.getPrivateKey(), ES256, "eckey"), null);
    }

    @Test
    public void bothAlgorithmsAreAcceptedByDefaultWithoutKid() throws Exception {
        assertAccepted(sign(rsa.getPrivateKey(), RS256, null), null);
        assertAccepted(sign(ec.getPrivateKey(), ES256, null), null);
    }

    @Test
    public void configuredAlgorithmExcludesTheOther() throws Exception {
        final String rs256 = sign(rsa.getPrivateKey(), RS256, "rskey");
        final String es256 = sign(ec.getPrivateKey(), ES256, "eckey");

        assertAccepted(rs256, RS256);
        assertRejected(es256, RS256);
        assertAccepted(es256, ES256);
        assertRejected(rs256, ES256);
    }

    @Test
    public void unknownKeyIsRejected() throws Exception {
        assertRejected(sign(RsaJwkGenerator.generateJwk(2048).getPrivateKey(), RS256, "rskey"), null);
        assertRejected(sign(EcJwkGenerator.generateJwk(EllipticCurves.P256).getPrivateKey(), ES256, "eckey"), null);
    }

    @Test
    public void kidOfTheOtherKeyTypeIsRejected() throws Exception {
        assertRejected(sign(rsa.getPrivateKey(), RS256, "eckey"), null);
        assertRejected(sign(ec.getPrivateKey(), ES256, "rskey"), null);
    }

    @Test
    public void unsignedAndSymmetricTokensAreRejected() throws Exception {
        assertRejected(sign(null, AlgorithmIdentifiers.NONE, "rskey"), null);
        // the public key must not be usable as a shared secret
        assertRejected(sign(new HmacKey(rsa.getPublicKey().getEncoded()), AlgorithmIdentifiers.HMAC_SHA256, "rskey"), null);
    }

    private static void assertAccepted(final String token, final String algorithm) throws Exception {
        assertEquals("alice", MPJWTFilter.ValidateJSonWebToken.parse(token, config(algorithm)).getName());
    }

    private static void assertRejected(final String token, final String algorithm) {
        assertThrows(ParseException.class, () -> MPJWTFilter.ValidateJSonWebToken.parse(token, config(algorithm)));
    }

    private static String sign(final Key key, final String algorithm, final String kid) throws Exception {
        final JwtClaims claims = new JwtClaims();
        claims.setSubject("alice");
        claims.setIssuer("https://server.example.com");
        claims.setExpirationTimeMinutesInTheFuture(5);
        claims.setIssuedAtToNow();

        final JsonWebSignature jws = new JsonWebSignature();
        jws.setAlgorithmConstraints(AlgorithmConstraints.NO_CONSTRAINTS);
        jws.setPayload(claims.toJson());
        jws.setKey(key);
        jws.setAlgorithmHeaderValue(algorithm);
        if (kid != null) {
            jws.setKeyIdHeaderValue(kid);
        }
        return jws.getCompactSerialization();
    }

    private static JWTAuthConfiguration config(final String algorithm) {
        final Map<String, Key> publicKeys = new LinkedHashMap<>();
        publicKeys.put("rskey", rsa.getPublicKey());
        publicKeys.put("eckey", ec.getPublicKey());
        return new JWTAuthConfiguration(() -> publicKeys, "https://server.example.com", false, new String[0],
                LinkedHashMap::new, "Authorization", null, null, algorithm, null, 0);
    }
}
