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

import aprilflow.sdk.auth.TokenProvider;
import aprilflow.sdk.notification.AprilFlowNotificationClient;
import aprilflow.sdk.notification.AuthenticatedNotificationClient;
import aprilflow.sdk.notification.NotificationRequest;
import aprilflow.sdk.notification.NotificationSubscription;

import org.junit.jupiter.api.Test;

import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

public final class NotificationAuthenticationTest
{
    private static final String PATH = "/message/v1/pub/notifications";

    public NotificationAuthenticationTest()
    {
    }

    @Test
    public void testNotificationHeadersResolveAccessTokenPerConnection()
    {
        SequenceTokenProvider tokens = new SequenceTokenProvider(3);
        CapturingNotificationClient notificationClient = new CapturingNotificationClient();
        AuthenticatedNotificationClient client = new AuthenticatedNotificationClient(notificationClient,
            tokens);

        NotificationRequest request = NotificationRequest.of(PATH, notification -> {}, null)
            .header(HttpHeaders.ACCEPT, MediaType.SERVER_SENT_EVENTS);

        client.listen(request);

        NotificationRequest authenticatedRequest = notificationClient.request();

        Map<String, String> firstConnection = authenticatedRequest.resolveHeaders();
        Map<String, String> secondConnection = authenticatedRequest.resolveHeaders();

        assertThat(authenticatedRequest.headers().get(HttpHeaders.AUTHORIZATION))
            .isEqualTo("Bearer token-1");

        assertThat(firstConnection.get(HttpHeaders.AUTHORIZATION))
            .isEqualTo("Bearer token-2");

        assertThat(secondConnection.get(HttpHeaders.AUTHORIZATION))
            .isEqualTo("Bearer token-3");

        assertThat(firstConnection.get(HttpHeaders.ACCEPT))
            .isEqualTo(MediaType.SERVER_SENT_EVENTS);

        assertThat(tokens.calls()).isEqualTo(3);
    }

    @Test
    public void testNotificationHeadersWithoutAccessTokenSupplier()
    {
        NotificationRequest request;
        Map<String, String> headers;

        request = NotificationRequest.of(PATH, notification -> {}, null)
            .header(HttpHeaders.AUTHORIZATION, "Bearer static-token")
            .header(HttpHeaders.ACCEPT, MediaType.SERVER_SENT_EVENTS);

        headers = request.resolveHeaders();

        assertThat(request.accessToken()).isNull();
        assertThat(headers.get(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer static-token");
        assertThat(headers.get(HttpHeaders.ACCEPT)).isEqualTo(MediaType.SERVER_SENT_EVENTS);
    }

    private static final class SequenceTokenProvider implements TokenProvider
    {
        private final int total;
        private final List<String> calls = new ArrayList<>();

        private SequenceTokenProvider(int total)
        {
            this.total = total;
        }

        private int calls()
        {
            return calls.size();
        }

        @Override
        public String accessToken()
        {
            calls.add("access");

            if (calls.size() > total)
            {
                throw new IllegalStateException("Unexpected access token request.");
            }

            return "token-" + calls.size();
        }

        @Override
        public void invalidate()
        {
        }
    }

    private static final class CapturingNotificationClient implements AprilFlowNotificationClient
    {
        private NotificationRequest request;

        private NotificationRequest request()
        {
            return request;
        }

        @Override
        public NotificationSubscription listen(NotificationRequest request)
        {
            this.request = request;

            return null;
        }
    }
}
