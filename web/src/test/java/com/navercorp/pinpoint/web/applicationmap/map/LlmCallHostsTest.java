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

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LlmCallHostsTest {

    @Test
    void hostsMatchWithoutTheDefaultPortsAndTheCase() {
        LlmCallHosts hosts = new LlmCallHosts();
        hosts.add("api.openai.com:443");
        hosts.add("LLM-Gateway.example.com:80");
        hosts.add("my-resource.openai.azure.com:8443");

        assertThat(hosts.contains("api.openai.com")).isTrue();
        assertThat(hosts.contains("API.OPENAI.COM:443")).isTrue();
        assertThat(hosts.contains("llm-gateway.example.com")).isTrue();
        assertThat(hosts.contains("my-resource.openai.azure.com:8443")).isTrue();
    }

    @Test
    void otherPortsAndHostsDoNotMatch() {
        LlmCallHosts hosts = new LlmCallHosts();
        hosts.add("api.openai.com");
        hosts.add("my-resource.openai.azure.com:8443");

        assertThat(hosts.contains("api.openai.com:8080")).isFalse();
        assertThat(hosts.contains("api.openai.com:8443")).isFalse();
        assertThat(hosts.contains("my-resource.openai.azure.com")).isFalse();
        assertThat(hosts.contains("api.anthropic.com")).isFalse();
    }

    @Test
    void noHost() {
        LlmCallHosts hosts = new LlmCallHosts();
        hosts.add(null);
        hosts.add("");
        hosts.add(":443");

        assertThat(hosts.contains(null)).isFalse();
        assertThat(hosts.contains("")).isFalse();
        assertThat(hosts.contains(":443")).isFalse();
        assertThat(LlmCallHosts.normalize(":80")).isNull();
    }
}
