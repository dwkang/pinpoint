/*
 * Copyright 2026 NAVER Corp.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.navercorp.pinpoint.web.applicationmap.map;

import org.jspecify.annotations.Nullable;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * The hosts that LLM calls went to, to leave out of a map the RPC call that carries each of them.
 * <p>
 * An LLM SDK sends a call with an HTTP client (OkHttp under openai-java and anthropic-java, httpx under an OTLP chat
 * span), and the plugin or the instrumentation of that client records the same request again, as an RPC call to the
 * host of the LLM endpoint. With no agent at the endpoint, the map would draw it as an UNKNOWN node beside the LLM
 * node of the call. An endpoint with an agent, such as an instrumented LLM gateway, keeps its link: its RPC call is
 * replaced by its application before a map asks for these hosts.
 * <p>
 * Hosts are compared in lower case and without the default HTTP ports: the LLM plugins write a port only when the
 * base URL has one, while an OTLP span writes {@code server.port} always.
 */
public final class LlmCallHosts {

    private final Set<String> hosts = new HashSet<>();

    public void add(@Nullable String host) {
        final String normalized = normalize(host);
        if (normalized != null) {
            hosts.add(normalized);
        }
    }

    public boolean contains(@Nullable String host) {
        final String normalized = normalize(host);
        return normalized != null && hosts.contains(normalized);
    }

    @Nullable
    static String normalize(@Nullable String host) {
        if (host == null || host.isEmpty()) {
            return null;
        }
        String normalized = host.toLowerCase(Locale.ROOT);
        if (normalized.endsWith(":443")) {
            normalized = normalized.substring(0, normalized.length() - ":443".length());
        } else if (normalized.endsWith(":80")) {
            normalized = normalized.substring(0, normalized.length() - ":80".length());
        }
        return normalized.isEmpty() ? null : normalized;
    }

    @Override
    public String toString() {
        return "LlmCallHosts" + hosts;
    }
}
