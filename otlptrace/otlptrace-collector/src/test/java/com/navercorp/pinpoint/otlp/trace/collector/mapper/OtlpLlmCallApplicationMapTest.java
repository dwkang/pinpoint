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

package com.navercorp.pinpoint.otlp.trace.collector.mapper;

import com.google.protobuf.ByteString;
import com.navercorp.pinpoint.collector.applicationmap.model.ApplicationMapBuilder;
import com.navercorp.pinpoint.collector.applicationmap.model.ApplicationMapModel;
import com.navercorp.pinpoint.collector.applicationmap.model.OutLinkRow;
import com.navercorp.pinpoint.collector.uid.service.StaticServiceLookupService;
import com.navercorp.pinpoint.common.server.bo.AnnotationBo;
import com.navercorp.pinpoint.common.server.bo.SpanBo;
import com.navercorp.pinpoint.common.server.bo.SpanChunkBo;
import com.navercorp.pinpoint.common.server.bo.SpanEventBo;
import com.navercorp.pinpoint.common.server.uid.ServiceUid;
import com.navercorp.pinpoint.common.trace.AnnotationKey;
import com.navercorp.pinpoint.common.trace.ServiceType;
import com.navercorp.pinpoint.common.trace.ServiceTypeFactory;
import com.navercorp.pinpoint.loader.service.ServiceTypeRegistryService;
import io.opentelemetry.proto.common.v1.KeyValue;
import io.opentelemetry.proto.resource.v1.Resource;
import io.opentelemetry.proto.trace.v1.ResourceSpans;
import io.opentelemetry.proto.trace.v1.ScopeSpans;
import io.opentelemetry.proto.trace.v1.Span;
import io.opentelemetry.proto.trace.v1.Status;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static com.navercorp.pinpoint.common.trace.ServiceTypeProperty.INCLUDE_DESTINATION_ID;
import static com.navercorp.pinpoint.common.trace.ServiceTypeProperty.RECORD_STATISTICS;
import static com.navercorp.pinpoint.common.trace.ServiceTypeProperty.TERMINAL;
import static com.navercorp.pinpoint.otlp.trace.collector.mapper.OtlpAnyValueFactory.intVal;
import static com.navercorp.pinpoint.otlp.trace.collector.mapper.OtlpAnyValueFactory.kv;
import static com.navercorp.pinpoint.otlp.trace.collector.mapper.OtlpAnyValueFactory.strVal;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Cross-module: an OTLP GenAI span goes through the whole mapping into the collector's
 * {@link ApplicationMapBuilder} and makes exactly one server map link, to the LLM node of its
 * provider, as a plugin-recorded LLM call does.
 */
class OtlpLlmCallApplicationMapTest {

    private static final byte[] TRACE_ID = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16};
    private static final byte[] ROOT = {1, 1, 1, 1, 1, 1, 1, 1};
    private static final byte[] CALL = {2, 2, 2, 2, 2, 2, 2, 2};
    private static final byte[] ABSENT_PARENT = {7, 7, 7, 7, 7, 7, 7, 7};

    // same code and properties as the plugin type-provider.yml
    private static final ServiceType OPENAI = ServiceTypeFactory.of(3100, "OPENAI", "OPENAI", TERMINAL, RECORD_STATISTICS, INCLUDE_DESTINATION_ID);
    private static final ServiceType ANTHROPIC = ServiceTypeFactory.of(3200, "ANTHROPIC", "ANTHROPIC", TERMINAL, RECORD_STATISTICS, INCLUDE_DESTINATION_ID);
    private static final List<ServiceType> TYPES = List.of(OPENAI, ANTHROPIC, ServiceType.LLM,
            ServiceType.OPENTELEMETRY_SERVER, ServiceType.OPENTELEMETRY_INTERNAL, ServiceType.USER);

    private static final ServiceTypeRegistryService REGISTRY = new ServiceTypeRegistryService() {
        @Override
        public ServiceType findServiceType(int code) {
            return TYPES.stream().filter(type -> type.getCode() == code).findFirst().orElse(ServiceType.UNDEFINED);
        }

        @Override
        public ServiceType findServiceTypeByName(String typeName) {
            return TYPES.stream().filter(type -> type.getName().equals(typeName)).findFirst().orElse(ServiceType.UNDEFINED);
        }

        @Override
        public List<ServiceType> findDesc(String desc) {
            return List.of();
        }
    };

    private final OtlpTraceMapper mapper = OtlpTraceMapperTest.newMapper(REGISTRY,
            serviceName -> CompletableFuture.completedFuture(ServiceUid.DEFAULT));
    private final ApplicationMapBuilder builder = new ApplicationMapBuilder(REGISTRY, new StaticServiceLookupService());

    @Test
    void otelClientChatSpan_oneLinkToProviderNode() {
        Span root = root(Span.SpanKind.SPAN_KIND_SERVER, "POST /chat");
        Span call = call(CALL, ROOT, Span.SpanKind.SPAN_KIND_CLIENT, "chat gpt-4o", Status.StatusCode.STATUS_CODE_OK,
                kv("gen_ai.provider.name", strVal("openai")),
                kv("gen_ai.operation.name", strVal("chat")),
                kv("gen_ai.request.model", strVal("gpt-4o")),
                kv("gen_ai.usage.input_tokens", intVal(120)),
                kv("gen_ai.usage.output_tokens", intVal(30)),
                kv("server.address", strVal("api.openai.com")),
                kv("server.port", intVal(443)));

        List<OutLinkRow> links = outLinks(map(root, call));

        assertThat(links).hasSize(1);
        OutLinkRow link = links.get(0);
        assertThat(link.selfVertex().applicationName()).isEqualTo("app-1");
        assertThat(link.outVertex().applicationName()).isEqualTo("api.openai.com");
        assertThat(link.outVertex().serviceType()).isEqualTo(OPENAI);
        assertThat(link.outHost()).isEqualTo("api.openai.com:443");
        // the whole call is one event: its elapsed time is the span's duration
        assertThat(link.elapsed()).isEqualTo(1000);
        assertThat(link.error()).isFalse();
    }

    @Test
    void claudeCodeLlmRequest_oneLinkToAnthropicNode() {
        Span root = root(Span.SpanKind.SPAN_KIND_INTERNAL, "claude_code.interaction");
        Span call = call(CALL, ROOT, Span.SpanKind.SPAN_KIND_INTERNAL, "claude_code.llm_request", Status.StatusCode.STATUS_CODE_UNSET,
                claudeCodeAttributes());

        List<OutLinkRow> links = outLinks(map(root, call));

        assertThat(links).hasSize(1);
        assertThat(links.get(0).outVertex().applicationName()).isEqualTo("anthropic");
        assertThat(links.get(0).outVertex().serviceType()).isEqualTo(ANTHROPIC);
        assertThat(links.get(0).outHost()).isNull();
        assertThat(links.get(0).error()).isFalse();
    }

    @Test
    void claudeCodeLlmRequest_failed_errorLink() {
        Span root = root(Span.SpanKind.SPAN_KIND_INTERNAL, "claude_code.interaction");
        Span call = call(CALL, ROOT, Span.SpanKind.SPAN_KIND_INTERNAL, "claude_code.llm_request", Status.StatusCode.STATUS_CODE_ERROR,
                claudeCodeAttributes());

        List<OutLinkRow> links = outLinks(map(root, call));

        assertThat(links).hasSize(1);
        assertThat(links.get(0).error()).isTrue();
    }

    @Test
    void llmRequestBeforeItsParent_spanChunk_oneLink() {
        // a batch that exports the llm_request before the interaction it belongs to ends
        Span call = call(CALL, ABSENT_PARENT, Span.SpanKind.SPAN_KIND_INTERNAL, "claude_code.llm_request", Status.StatusCode.STATUS_CODE_UNSET,
                claudeCodeAttributes());

        OtlpTraceMapperData data = mapper.map(resourceSpans(call));

        assertThat(data.getSpanBoList()).isEmpty();
        assertThat(data.getSpanChunkBoList()).hasSize(1);
        SpanChunkBo chunk = data.getSpanChunkBoList().get(0);
        ApplicationMapModel model = builder.build(chunk);
        assertThat(model.getOutLinks()).hasSize(1);
        assertThat(model.getOutLinks().get(0).outVertex().serviceType()).isEqualTo(ANTHROPIC);
    }

    @Test
    void rootChatSpan_oneLinkToProviderNode() {
        // a call made outside any request (a batch job, a script): the chat span is the trace root
        Span call = root(Span.SpanKind.SPAN_KIND_CLIENT, "chat gpt-4o",
                kv("gen_ai.provider.name", strVal("openai")),
                kv("gen_ai.operation.name", strVal("chat")),
                kv("gen_ai.request.model", strVal("gpt-4o")),
                kv("server.address", strVal("api.openai.com")),
                kv("server.port", intVal(443)));

        SpanBo spanBo = map(call);
        List<OutLinkRow> links = outLinks(spanBo);

        assertThat(links).hasSize(1);
        OutLinkRow link = links.get(0);
        assertThat(link.selfVertex().applicationName()).isEqualTo("app-1");
        assertThat(link.outVertex().applicationName()).isEqualTo("api.openai.com");
        assertThat(link.outVertex().serviceType()).isEqualTo(OPENAI);
        assertThat(link.outHost()).isEqualTo("api.openai.com:443");
        assertThat(link.elapsed()).isEqualTo(2000);
        // the call's gen_ai.* annotations are on its event only, and the web nests the event under the span
        assertThat(spanBo.getAnnotationBoList()).noneMatch(annotation -> annotation.getKey() == AnnotationKey.GEN_AI_PROVIDER_NAME.getCode());
        SpanEventBo event = spanBo.getSpanEventBoList().get(0);
        assertThat(annotationValue(event, AnnotationKey.GEN_AI_PROVIDER_NAME)).isEqualTo("openai");
        assertThat(annotationValue(event, AnnotationKey.OPENTELEMETRY_PARENT_SPAN_ID)).isEqualTo(spanBo.getSpanId());
    }

    @Test
    void claudeCodeStandaloneLlmRequest_oneLinkToAnthropicNode() {
        // an llm_request with no interaction open (a background call) is a root span
        Span call = root(Span.SpanKind.SPAN_KIND_INTERNAL, "claude_code.llm_request", claudeCodeAttributes());

        List<OutLinkRow> links = outLinks(map(call));

        assertThat(links).hasSize(1);
        assertThat(links.get(0).outVertex().applicationName()).isEqualTo("anthropic");
        assertThat(links.get(0).outVertex().serviceType()).isEqualTo(ANTHROPIC);
    }

    @Test
    void serverSpanWithGenAiAttributes_noLink() {
        // a model server's own entry span is not a call: the caller's span counts the call
        Span server = root(Span.SpanKind.SPAN_KIND_SERVER, "POST /v1/chat/completions",
                kv("gen_ai.system", strVal("vllm")),
                kv("gen_ai.request.model", strVal("llama-3")));

        SpanBo spanBo = map(server);

        assertThat(outLinks(spanBo)).isEmpty();
        assertThat(spanBo.getSpanEventBoList()).isEmpty();
        assertThat(spanBo.getAnnotationBoList()).anyMatch(annotation -> annotation.getKey() == AnnotationKey.GEN_AI_PROVIDER_NAME.getCode());
    }

    @Test
    void agentSpanOverChatSpan_onlyTheChatLinks() {
        byte[] agent = {3, 3, 3, 3, 3, 3, 3, 3};
        Span root = root(Span.SpanKind.SPAN_KIND_SERVER, "POST /agent");
        Span invokeAgent = call(agent, ROOT, Span.SpanKind.SPAN_KIND_INTERNAL, "invoke_agent planner", Status.StatusCode.STATUS_CODE_UNSET,
                kv("gen_ai.provider.name", strVal("openai")),
                kv("gen_ai.operation.name", strVal("invoke_agent")),
                kv("gen_ai.request.model", strVal("gpt-4o")));
        Span chat = call(CALL, agent, Span.SpanKind.SPAN_KIND_CLIENT, "chat gpt-4o", Status.StatusCode.STATUS_CODE_UNSET,
                kv("gen_ai.provider.name", strVal("openai")),
                kv("gen_ai.operation.name", strVal("chat")),
                kv("gen_ai.request.model", strVal("gpt-4o")),
                kv("server.address", strVal("api.openai.com")));

        List<OutLinkRow> links = outLinks(map(root, invokeAgent, chat));

        assertThat(links).hasSize(1);
        assertThat(links.get(0).outVertex().applicationName()).isEqualTo("api.openai.com");
    }

    private static KeyValue[] claudeCodeAttributes() {
        return new KeyValue[]{
                kv("gen_ai.system", strVal("anthropic")),
                kv("gen_ai.request.model", strVal("claude-sonnet-4-5")),
                kv("model", strVal("claude-sonnet-4-5")),
                kv("input_tokens", intVal(12)),
                kv("output_tokens", intVal(340)),
                kv("cache_read_tokens", intVal(5000)),
                kv("cache_creation_tokens", intVal(0)),
                kv("ttft_ms", intVal(812)),
                kv("duration_ms", intVal(1000))};
    }

    private SpanBo map(Span... spans) {
        OtlpTraceMapperData data = mapper.map(resourceSpans(spans));
        assertThat(data.getSpanBoList()).hasSize(1);
        assertThat(data.getSpanChunkBoList()).isEmpty();
        return data.getSpanBoList().get(0);
    }

    private List<OutLinkRow> outLinks(SpanBo spanBo) {
        return builder.build(spanBo).getOutLinks();
    }

    private static Object annotationValue(SpanEventBo event, AnnotationKey key) {
        return event.getAnnotationBoList().stream()
                .filter(annotation -> annotation.getKey() == key.getCode())
                .map(AnnotationBo::getValue)
                .findFirst()
                .orElse(null);
    }

    private static Span root(Span.SpanKind kind, String name, KeyValue... attributes) {
        Span.Builder builder = Span.newBuilder()
                .setName(name)
                .setTraceId(ByteString.copyFrom(TRACE_ID))
                .setSpanId(ByteString.copyFrom(ROOT))
                .setKindValue(kind.getNumber())
                .setStartTimeUnixNano(1_000_000_000L)
                .setEndTimeUnixNano(3_000_000_000L);
        for (KeyValue attribute : attributes) {
            builder.addAttributes(attribute);
        }
        return builder.build();
    }

    private static Span call(byte[] spanId, byte[] parentSpanId, Span.SpanKind kind, String name,
                             Status.StatusCode status, KeyValue... attributes) {
        Span.Builder builder = Span.newBuilder()
                .setName(name)
                .setTraceId(ByteString.copyFrom(TRACE_ID))
                .setSpanId(ByteString.copyFrom(spanId))
                .setParentSpanId(ByteString.copyFrom(parentSpanId))
                .setKindValue(kind.getNumber())
                .setStartTimeUnixNano(1_500_000_000L)
                .setEndTimeUnixNano(2_500_000_000L)
                .setStatus(Status.newBuilder().setCode(status));
        for (KeyValue attribute : attributes) {
            builder.addAttributes(attribute);
        }
        return builder.build();
    }

    private static List<ResourceSpans> resourceSpans(Span... spans) {
        Resource resource = Resource.newBuilder()
                .addAttributes(kv("pinpoint.applicationName", strVal("app-1")))
                .addAttributes(kv("pinpoint.agentId", strVal("agent-1")))
                .build();
        ScopeSpans.Builder scope = ScopeSpans.newBuilder();
        for (Span span : spans) {
            scope.addSpans(span);
        }
        return List.of(ResourceSpans.newBuilder().setResource(resource).addScopeSpans(scope).build());
    }
}
