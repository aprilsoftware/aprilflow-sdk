/*
 * Copyright 2026 April Software
 * 
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership. The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package aprilflow.sdk.tests;

import aprilflow.sdk.AprilFlowException;
import aprilflow.sdk.auth.UserKeyTokenProvider;
import aprilflow.sdk.http.AprilFlowHttpClient;
import aprilflow.sdk.http.HttpRequest;
import aprilflow.sdk.http.HttpResponse;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public final class UserKeyTokenProviderTest
{
    // Each scenario queues the identity responses in the exact order the provider is
    // expected to call them. A login that yields an expired pair reproduces the state a
    // client reaches once its cached session has died.

    private static final String USER_KEY = "user-key";

    private static final String ACCESS_TOKEN_PATH = "/identity/v1/pub/tenants/auth/token/key";
    private static final String REFRESH_TOKEN_PATH = "/identity/v1/pub/tenants/auth/token/refresh";
    private static final String REFRESH_ACCESS_PATH = "/identity/v1/pub/tenants/auth/refresh";

    private static final long HOUR = 3600L;
    private static final long DAY = 24L * HOUR;

    public UserKeyTokenProviderTest()
    {
    }

    @Test
    public void testObtainsAccessAndRefreshTokensOnce()
    {
        StubHttpClient http = new StubHttpClient();

        String accessToken = token(HOUR, 1);
        String refreshToken = token(7 * DAY, 101);

        http.enqueue(200, accessToken)
            .enqueue(200, refreshToken);

        UserKeyTokenProvider provider = new UserKeyTokenProvider(http, USER_KEY);

        assertThat(provider.accessToken()).isEqualTo(accessToken);
        assertThat(provider.accessToken()).isEqualTo(accessToken);

        assertThat(http.paths()).containsExactly(ACCESS_TOKEN_PATH, REFRESH_TOKEN_PATH);
        assertThat(http.authorization(0)).isEqualTo("Bearer " + USER_KEY);
        assertThat(http.authorization(1)).isEqualTo("Bearer " + accessToken);
    }

    @Test
    public void testReloginsWithUserKeyWhenCachedSessionExpired()
    {
        StubHttpClient http = new StubHttpClient();

        String expiredAccess = token(-HOUR, 1);
        String expiredRefresh = token(-HOUR, 101);
        String renewedAccess = token(HOUR, 2);
        String renewedRefresh = token(7 * DAY, 102);

        http.enqueue(200, expiredAccess)
            .enqueue(200, expiredRefresh)
            .enqueue(200, renewedAccess)
            .enqueue(200, renewedRefresh);

        UserKeyTokenProvider provider = new UserKeyTokenProvider(http, USER_KEY);

        provider.accessToken();

        assertThat(provider.accessToken()).isEqualTo(renewedAccess);

        assertThat(http.paths()).containsExactly(ACCESS_TOKEN_PATH,
            REFRESH_TOKEN_PATH,
            ACCESS_TOKEN_PATH,
            REFRESH_TOKEN_PATH);

        assertThat(http.authorization(2)).isEqualTo("Bearer " + USER_KEY);
    }

    @Test
    public void testRefreshesAccessTokenWithoutRenewingLongLivedRefreshToken()
    {
        StubHttpClient http = new StubHttpClient();

        String expiredAccess = token(-HOUR, 1);
        String refreshToken = token(7 * DAY, 101);
        String refreshedAccess = token(HOUR, 2);

        http.enqueue(200, expiredAccess)
            .enqueue(200, refreshToken)
            .enqueue(200, refreshedAccess);

        UserKeyTokenProvider provider = new UserKeyTokenProvider(http, USER_KEY);

        provider.accessToken();

        assertThat(provider.accessToken()).isEqualTo(refreshedAccess);

        assertThat(http.paths()).containsExactly(ACCESS_TOKEN_PATH, REFRESH_TOKEN_PATH, REFRESH_ACCESS_PATH);

        assertThat(http.authorization(2)).isEqualTo("Bearer " + refreshToken);
    }

    @Test
    public void testRenewsRefreshTokenExpiringWithinRenewalWindow()
    {
        StubHttpClient http = new StubHttpClient();

        String expiredAccess = token(-HOUR, 1);
        String expiringRefresh = token(2 * HOUR, 101);
        String refreshedAccess = token(HOUR, 2);
        String renewedRefresh = token(7 * DAY, 102);

        http.enqueue(200, expiredAccess)
            .enqueue(200, expiringRefresh)
            .enqueue(200, refreshedAccess)
            .enqueue(200, renewedRefresh);

        UserKeyTokenProvider provider = new UserKeyTokenProvider(http, USER_KEY);

        provider.accessToken();

        assertThat(provider.accessToken()).isEqualTo(refreshedAccess);

        assertThat(http.paths()).containsExactly(ACCESS_TOKEN_PATH,
            REFRESH_TOKEN_PATH,
            REFRESH_ACCESS_PATH,
            REFRESH_TOKEN_PATH);

        assertThat(http.authorization(3)).isEqualTo("Bearer " + refreshedAccess);
    }

    @Test
    public void testReloginsWithUserKeyWhenRefreshTokenRejected()
    {
        StubHttpClient http = new StubHttpClient();

        String expiredAccess = token(-HOUR, 1);
        String rejectedRefresh = token(7 * DAY, 101);
        String renewedAccess = token(HOUR, 2);
        String renewedRefresh = token(7 * DAY, 102);

        http.enqueue(200, expiredAccess)
            .enqueue(200, rejectedRefresh)
            .enqueue(401, "refresh token rejected")
            .enqueue(200, renewedAccess)
            .enqueue(200, renewedRefresh);

        UserKeyTokenProvider provider = new UserKeyTokenProvider(http, USER_KEY);

        provider.accessToken();

        assertThat(provider.accessToken()).isEqualTo(renewedAccess);

        assertThat(http.paths()).containsExactly(ACCESS_TOKEN_PATH,
            REFRESH_TOKEN_PATH,
            REFRESH_ACCESS_PATH,
            ACCESS_TOKEN_PATH,
            REFRESH_TOKEN_PATH);
    }

    @Test
    public void testPropagatesUnexpectedRefreshFailure()
    {
        StubHttpClient http = new StubHttpClient();

        http.enqueue(200, token(-HOUR, 1))
            .enqueue(200, token(7 * DAY, 101))
            .enqueue(500, "identity service unavailable");

        UserKeyTokenProvider provider = new UserKeyTokenProvider(http, USER_KEY);

        provider.accessToken();

        assertThatThrownBy(() -> provider.accessToken())
            .isInstanceOf(AprilFlowException.class)
            .hasMessageContaining("500");

        assertThat(http.paths()).containsExactly(ACCESS_TOKEN_PATH, REFRESH_TOKEN_PATH, REFRESH_ACCESS_PATH);
    }

    private static String token(long expiresInSeconds, int version)
    {
        long expirationTime;
        String header;
        String payload;

        expirationTime = Instant.now().getEpochSecond() + expiresInSeconds;

        header = encode("{\"alg\":\"none\",\"typ\":\"JWT\"}");
        payload = encode("{\"exp\":" + expirationTime + ",\"token-version\":" + version + "}");

        return header + "." + payload + ".signature";
    }

    private static String encode(String value)
    {
        return Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static final class StubHttpClient implements AprilFlowHttpClient
    {
        private final List<HttpResponse> responses = new ArrayList<>();
        private final List<String> paths = new ArrayList<>();
        private final List<String> authorizations = new ArrayList<>();

        private StubHttpClient enqueue(int statusCode, String body)
        {
            responses.add(new HttpResponse(statusCode, Collections.emptyMap(), body));

            return this;
        }

        private List<String> paths()
        {
            return List.copyOf(paths);
        }

        private String authorization(int index)
        {
            return authorizations.get(index);
        }

        @Override
        public HttpResponse execute(HttpRequest request)
        {
            paths.add(request.path());
            authorizations.add(request.headers().get("Authorization"));

            return responses.remove(0);
        }
    }
}
