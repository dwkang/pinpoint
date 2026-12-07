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

package com.navercorp.pinpoint.collector.applicationmap.model;

import com.navercorp.pinpoint.collector.uid.service.ServiceLookupService;
import com.navercorp.pinpoint.common.server.applicationmap.Vertex;
import com.navercorp.pinpoint.common.server.bo.AnnotationBo;
import com.navercorp.pinpoint.common.server.bo.ExceptionInfo;
import com.navercorp.pinpoint.common.server.bo.ParentApplication;
import com.navercorp.pinpoint.common.server.bo.SpanBo;
import com.navercorp.pinpoint.common.server.bo.SpanChunkBo;
import com.navercorp.pinpoint.common.server.bo.SpanEventBo;
import com.navercorp.pinpoint.common.server.uid.ServiceUid;
import com.navercorp.pinpoint.common.trace.AnnotationKey;
import com.navercorp.pinpoint.common.trace.HistogramSchema;
import com.navercorp.pinpoint.common.trace.HistogramSlot;
import com.navercorp.pinpoint.common.trace.ServiceType;
import com.navercorp.pinpoint.common.trace.ServiceTypeFactory;
import com.navercorp.pinpoint.common.trace.ServiceTypeProperty;
import com.navercorp.pinpoint.loader.service.ServiceTypeRegistryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.when;

class ApplicationMapBuilderTest {

    private static final ServiceType APP_TYPE = ServiceTypeFactory.of(1210, "TEST_APP");
    private static final ServiceType RPC_TYPE = ServiceTypeFactory.of(9055, "TEST_RPC_CLIENT",
            ServiceTypeProperty.TERMINAL, ServiceTypeProperty.RECORD_STATISTICS, ServiceTypeProperty.INCLUDE_DESTINATION_ID);
    private static final ServiceType INTERNAL_TYPE = ServiceTypeFactory.of(5011, "TEST_INTERNAL");
    private static final ServiceType QUEUE_TYPE = ServiceTypeFactory.of(8990, "TEST_QUEUE",
            ServiceTypeProperty.QUEUE, ServiceTypeProperty.RECORD_STATISTICS);
    private static final ServiceType DB_TYPE = ServiceTypeFactory.of(2101, "TEST_DB",
            ServiceTypeProperty.TERMINAL, ServiceTypeProperty.RECORD_STATISTICS, ServiceTypeProperty.INCLUDE_DESTINATION_ID);
    private static final ServiceType LLM_TYPE = ServiceTypeFactory.of(3100, "TEST_LLM",
            ServiceTypeProperty.TERMINAL, ServiceTypeProperty.RECORD_STATISTICS, ServiceTypeProperty.INCLUDE_DESTINATION_ID);
    // the type of the event that completes a stream or an asynchronous call, whose desc is the request type's
    private static final ServiceType LLM_INTERNAL_TYPE = ServiceTypeFactory.of(3101, "TEST_LLM_INTERNAL", "TEST_LLM");

    private static final long ACCEPT_TIME = 1000L;

    private ApplicationMapBuilder builder;

    @BeforeEach
    void setUp() {
        ServiceTypeRegistryService registry = Mockito.mock(ServiceTypeRegistryService.class);
        when(registry.findServiceType(APP_TYPE.getCode())).thenReturn(APP_TYPE);
        when(registry.findServiceType(RPC_TYPE.getCode())).thenReturn(RPC_TYPE);
        when(registry.findServiceType(INTERNAL_TYPE.getCode())).thenReturn(INTERNAL_TYPE);
        when(registry.findServiceType(QUEUE_TYPE.getCode())).thenReturn(QUEUE_TYPE);
        when(registry.findServiceType(DB_TYPE.getCode())).thenReturn(DB_TYPE);
        when(registry.findServiceType(LLM_TYPE.getCode())).thenReturn(LLM_TYPE);
        when(registry.findServiceType(LLM_INTERNAL_TYPE.getCode())).thenReturn(LLM_INTERNAL_TYPE);
        // as ServiceTypeRegistry: only the RECORD_STATISTICS and ALIAS types
        when(registry.findDesc(LLM_TYPE.getDesc())).thenReturn(List.of(LLM_TYPE));
        ServiceLookupService serviceLookupService = Mockito.mock(ServiceLookupService.class);
        when(serviceLookupService.getServiceUid(Mockito.any()))
                .thenReturn(CompletableFuture.completedFuture(ServiceUid.DEFAULT));
        this.builder = new ApplicationMapBuilder(registry, serviceLookupService);
    }

    private SpanBo newSpan() {
        SpanBo span = new SpanBo();
        span.getSpanOwner().setAgentId("agent1");
        span.getSpanOwner().setApplicationName("app1");
        span.setServiceType(APP_TYPE.getCode());
        span.setApplicationServiceType(APP_TYPE.getCode());
        span.setElapsed(100);
        span.setEndPoint("self:8080");
        span.setCollectorAcceptTime(ACCEPT_TIME);
        return span;
    }

    private SpanEventBo newRpcEvent() {
        SpanEventBo event = new SpanEventBo();
        event.setServiceType(RPC_TYPE.getCode());
        event.setDestinationId("dest");
        event.setEndPoint("dest:8080");
        event.setEndElapsed(20);
        return event;
    }

    private Vertex selfVertex(SpanBo span) {
        return Vertex.of(span.getServiceUid().getUid(), "app1", APP_TYPE);
    }

    @Test
    void buildRootSpan() {
        SpanBo span = newSpan();
        span.setParentSpanId(-1);
        span.addSpanEvent(newRpcEvent());

        ApplicationMapModel model = builder.build(span);

        assertThat(model.getRequestTime()).isEqualTo(ACCEPT_TIME);

        final Vertex self = selfVertex(span);
        final Vertex user = Vertex.of(self.serviceUid(), "app1", ServiceType.USER);
        final Vertex dest = Vertex.of(self.serviceUid(), "dest", RPC_TYPE);

        // root span: self <- USER, span event: dest <- self
        assertThat(model.getInLinks()).containsExactly(
                new InLinkRow(self, user, "_", 100, false),
                new InLinkRow(dest, self, "self:8080", 20, false));

        // span event: self -> dest
        assertThat(model.getOutLinks()).containsExactly(
                new OutLinkRow(self, dest, "dest:8080", 20, false));

        assertThat(model.getResponseTimes()).containsExactly(
                new ResponseTimeRow(self, "agent1", 100, false));

        assertThat(model.getAcceptorHosts()).isEmpty();
    }

    @Test
    void buildChildSpan() {
        SpanBo span = newSpan();
        span.setParentSpanId(10);
        span.setAcceptorHost("self.example.com");
        span.setParentApplication(ParentApplication.of(null, "parentApp", APP_TYPE.getCode()));
        span.setErrCode(1);

        ApplicationMapModel model = builder.build(span);

        final Vertex self = selfVertex(span);
        final Vertex parent = Vertex.of(self.serviceUid(), "parentApp", APP_TYPE);

        assertThat(model.getAcceptorHosts()).containsExactly(
                new AcceptorHostRow(parent, self, "self.example.com"));

        assertThat(model.getInLinks()).containsExactly(
                new InLinkRow(self, parent, "_", 100, true));

        assertThat(model.getOutLinks()).isEmpty();

        assertThat(model.getResponseTimes()).containsExactly(
                new ResponseTimeRow(self, "agent1", 100, true));
    }

    @Test
    void buildChildSpanWithoutParentApplication() {
        SpanBo span = newSpan();
        span.setParentSpanId(10);

        ApplicationMapModel model = builder.build(span);

        // invalid span: no links, response time only
        assertThat(model.getInLinks()).isEmpty();
        assertThat(model.getOutLinks()).isEmpty();
        assertThat(model.getResponseTimes()).hasSize(1);
    }

    @Test
    void buildSpanEventStatSkipsNonStatisticsType() {
        SpanBo span = newSpan();
        span.setParentSpanId(-1);
        SpanEventBo internalEvent = new SpanEventBo();
        internalEvent.setServiceType(INTERNAL_TYPE.getCode());
        span.addSpanEvent(internalEvent);

        ApplicationMapModel model = builder.build(span);

        // only the root span's USER in-link, no event links
        assertThat(model.getInLinks()).hasSize(1);
        assertThat(model.getOutLinks()).isEmpty();
    }

    private SpanEventBo newTerminalEvent(ServiceType type, String destinationId) {
        SpanEventBo event = new SpanEventBo();
        event.setServiceType(type.getCode());
        event.setDestinationId(destinationId);
        event.setEndPoint("host:443");
        event.setEndElapsed(20);
        return event;
    }

    @Test
    void buildSpanEventWithoutDestinationUsesTheUnknownNodeOfItsCategory() {
        SpanBo span = newSpan();
        span.setParentSpanId(-1);
        span.addSpanEvent(withAnnotations(newTerminalEvent(LLM_TYPE, null), provider()));
        span.addSpanEvent(newTerminalEvent(DB_TYPE, null));
        span.addSpanEvent(withAnnotations(newTerminalEvent(LLM_TYPE, "api.openai.com"), provider()));
        // no unknown node for the other categories: the event is skipped
        span.addSpanEvent(newTerminalEvent(RPC_TYPE, null));

        ApplicationMapModel model = builder.build(span);

        final Vertex self = selfVertex(span);
        assertThat(model.getOutLinks()).containsExactly(
                new OutLinkRow(self, Vertex.of(self.serviceUid(), "UNKNOWN_LLM", LLM_TYPE), "host:443", 20, false),
                new OutLinkRow(self, Vertex.of(self.serviceUid(), "UNKNOWN_DATABASE", DB_TYPE), "host:443", 20, false),
                new OutLinkRow(self, Vertex.of(self.serviceUid(), "api.openai.com", LLM_TYPE), "host:443", 20, false));
    }

    // An LLM call is recorded once, on the span event that completes it (LlmCallCompletion), as the LLM statistics
    // read it: the node of the request type, the elapsed time of the call, and its status.

    private static final String LLM_DESTINATION = "api.openai.com";

    private static SpanEventBo newLlmEvent(ServiceType type, int startElapsed, int endElapsed, AnnotationBo... annotations) {
        SpanEventBo event = new SpanEventBo();
        event.setServiceType(type.getCode());
        event.setDestinationId(LLM_DESTINATION);
        event.setEndPoint(LLM_DESTINATION + ":443");
        event.setStartElapsed(startElapsed);
        event.setEndElapsed(endElapsed);
        return withAnnotations(event, annotations);
    }

    private static SpanEventBo withAnnotations(SpanEventBo event, AnnotationBo... annotations) {
        for (AnnotationBo annotation : annotations) {
            event.addAnnotation(annotation);
        }
        return event;
    }

    private static AnnotationBo provider() {
        return AnnotationBo.of(AnnotationKey.GEN_AI_PROVIDER_NAME.getCode(), "openai");
    }

    private static AnnotationBo status(String status) {
        return AnnotationBo.of(AnnotationKey.GEN_AI_STATUS.getCode(), status);
    }

    private static AnnotationBo duration(double seconds) {
        return AnnotationBo.of(AnnotationKey.GEN_AI_CLIENT_OPERATION_DURATION.getCode(), seconds);
    }

    private static AnnotationBo stream() {
        return AnnotationBo.of(AnnotationKey.GEN_AI_REQUEST_STREAM.getCode(), true);
    }

    private SpanChunkBo newSpanChunk(SpanEventBo... events) {
        SpanChunkBo spanChunk = new SpanChunkBo();
        spanChunk.getSpanOwner().setAgentId("agent1");
        spanChunk.getSpanOwner().setApplicationName("app1");
        spanChunk.setApplicationServiceType(APP_TYPE.getCode());
        spanChunk.setEndPoint("self:8080");
        spanChunk.setCollectorAcceptTime(ACCEPT_TIME);
        spanChunk.addSpanEventBoList(List.of(events));
        return spanChunk;
    }

    private static Vertex llmVertex(Vertex self) {
        return Vertex.of(self.serviceUid(), LLM_DESTINATION, LLM_TYPE);
    }

    private static List<OutLinkRow> llmOutLinks(ApplicationMapModel model) {
        return model.getOutLinks().stream().filter(row -> row.outVertex().serviceType().isLlm()).toList();
    }

    private static List<InLinkRow> llmInLinks(ApplicationMapModel model) {
        return model.getInLinks().stream().filter(row -> row.inVertex().serviceType().isLlm()).toList();
    }

    private static HistogramSlot slot(OutLinkRow row) {
        return row.outVertex().serviceType().getHistogramSchema().findHistogramSlot(row.elapsed(), row.error());
    }

    @Test
    void llmSynchronousCallIsRecordedOnItsRequestEvent() {
        SpanBo span = newSpan();
        span.setParentSpanId(-1);
        span.addSpanEvent(newLlmEvent(LLM_TYPE, 10, 800, provider(), status("completed")));

        ApplicationMapModel model = builder.build(span);

        final Vertex self = selfVertex(span);
        assertThat(llmOutLinks(model)).containsExactly(
                new OutLinkRow(self, llmVertex(self), "api.openai.com:443", 800, false));
        assertThat(llmInLinks(model)).containsExactly(
                new InLinkRow(llmVertex(self), self, "self:8080", 800, false));
        assertThat(slot(llmOutLinks(model).get(0))).isSameAs(LLM_TYPE.getHistogramSchema().getFastSlot());
    }

    @Test
    void llmStreamIsRecordedOnItsCompletionEvent() {
        SpanBo span = newSpan();
        span.setParentSpanId(-1);
        // the request event covers the response headers only
        span.addSpanEvent(newLlmEvent(LLM_TYPE, 10, 300, stream()));
        // the caller read the stream on its own thread: the completion event is in the span, 6 s after the request
        span.addSpanEvent(newLlmEvent(LLM_INTERNAL_TYPE, 6010, 1, provider(), stream(), status("completed"), duration(6.0)));

        ApplicationMapModel model = builder.build(span);

        final Vertex self = selfVertex(span);
        // once, on the node of the request type, with the elapsed time of the stream
        assertThat(llmOutLinks(model)).containsExactly(
                new OutLinkRow(self, llmVertex(self), "api.openai.com:443", 6000, false));
        assertThat(llmInLinks(model)).containsExactly(
                new InLinkRow(llmVertex(self), self, "self:8080", 6000, false));
        assertThat(slot(llmOutLinks(model).get(0))).isSameAs(LLM_TYPE.getHistogramSchema().getNormalSlot());
    }

    @Test
    void llmAsynchronousCallIsRecordedOnItsCompletionEventInASpanChunk() {
        SpanBo span = newSpan();
        span.setParentSpanId(-1);
        // the request event ends when the future is returned
        span.addSpanEvent(newLlmEvent(LLM_TYPE, 10, 0));
        SpanChunkBo spanChunk = newSpanChunk(
                newLlmEvent(LLM_INTERNAL_TYPE, 0, 1, provider(), status("completed"), duration(2.345)));

        ApplicationMapModel spanModel = builder.build(span);
        ApplicationMapModel chunkModel = builder.build(spanChunk);

        assertThat(llmOutLinks(spanModel)).isEmpty();
        assertThat(llmInLinks(spanModel)).isEmpty();
        final Vertex self = Vertex.of(spanChunk.getServiceUid().getUid(), "app1", APP_TYPE);
        assertThat(llmOutLinks(chunkModel)).containsExactly(
                new OutLinkRow(self, llmVertex(self), "api.openai.com:443", 2345, false));
        assertThat(llmInLinks(chunkModel)).containsExactly(
                new InLinkRow(llmVertex(self), self, "self:8080", 2345, false));
    }

    @Test
    void llmCallWhoseEndIsNotObservedIsRecordedOnItsRequestEvent() {
        SpanBo span = newSpan();
        span.setParentSpanId(-1);
        // a stream that is not observed (profiler.openai.stream.enable=false): no status
        span.addSpanEvent(newLlmEvent(LLM_TYPE, 10, 200, provider(), stream()));

        ApplicationMapModel model = builder.build(span);

        final Vertex self = selfVertex(span);
        assertThat(llmOutLinks(model)).containsExactly(
                new OutLinkRow(self, llmVertex(self), "api.openai.com:443", 200, false));
        assertThat(llmInLinks(model)).hasSize(1);
    }

    @Test
    void llmCallFailures() {
        SpanBo span = newSpan();
        span.setParentSpanId(-1);
        SpanEventBo synchronousFailure = newLlmEvent(LLM_TYPE, 10, 150, provider(), status("error"));
        synchronousFailure.setExceptionInfo(new ExceptionInfo(7, "429"));
        span.addSpanEvent(synchronousFailure);
        // the future failed: an error status, no exception on the completion event
        SpanChunkBo spanChunk = newSpanChunk(
                newLlmEvent(LLM_INTERNAL_TYPE, 0, 1, provider(), status("error"), duration(0.75)));

        ApplicationMapModel spanModel = builder.build(span);
        ApplicationMapModel chunkModel = builder.build(spanChunk);

        final Vertex self = selfVertex(span);
        assertThat(llmOutLinks(spanModel)).containsExactly(
                new OutLinkRow(self, llmVertex(self), "api.openai.com:443", 150, true));
        assertThat(llmOutLinks(chunkModel)).containsExactly(
                new OutLinkRow(self, llmVertex(self), "api.openai.com:443", 750, true));
        assertThat(llmInLinks(chunkModel)).containsExactly(
                new InLinkRow(llmVertex(self), self, "self:8080", 750, true));
        final HistogramSchema schema = LLM_TYPE.getHistogramSchema();
        assertThat(slot(llmOutLinks(spanModel).get(0))).isSameAs(schema.getFastErrorSlot());
        assertThat(slot(llmOutLinks(chunkModel).get(0))).isSameAs(schema.getFastErrorSlot());
    }

    @Test
    void llmCompletionEventWithoutDestinationUsesTheUnknownLlmNode() {
        // a client whose base URL has no host records no destination
        SpanEventBo completion = newLlmEvent(LLM_INTERNAL_TYPE, 0, 1, provider(), status("completed"), duration(1.0));
        completion.setDestinationId(null);

        ApplicationMapModel model = builder.build(newSpanChunk(completion));

        assertThat(llmOutLinks(model)).extracting(OutLinkRow::outVertex)
                .extracting(Vertex::applicationName, Vertex::serviceType)
                .containsExactly(tuple("UNKNOWN_LLM", LLM_TYPE));
    }

    @Test
    void buildSpanChunk() {
        SpanChunkBo spanChunk = new SpanChunkBo();
        spanChunk.getSpanOwner().setAgentId("agent1");
        spanChunk.getSpanOwner().setApplicationName("app1");
        spanChunk.setApplicationServiceType(APP_TYPE.getCode());
        spanChunk.setEndPoint("self:8080");
        spanChunk.setCollectorAcceptTime(ACCEPT_TIME);
        spanChunk.addSpanEventBoList(List.of(newRpcEvent()));

        ApplicationMapModel model = builder.build(spanChunk);

        final Vertex self = Vertex.of(spanChunk.getServiceUid().getUid(), "app1", APP_TYPE);
        final Vertex dest = Vertex.of(self.serviceUid(), "dest", RPC_TYPE);

        assertThat(model.getOutLinks()).containsExactly(
                new OutLinkRow(self, dest, "dest:8080", 20, false));
        assertThat(model.getInLinks()).containsExactly(
                new InLinkRow(dest, self, "self:8080", 20, false));
        assertThat(model.getResponseTimes()).isEmpty();
        assertThat(model.getAcceptorHosts()).isEmpty();
    }

    @Test
    void buildEmptySpanChunk() {
        SpanChunkBo spanChunk = new SpanChunkBo();
        spanChunk.setCollectorAcceptTime(ACCEPT_TIME);

        ApplicationMapModel model = builder.build(spanChunk);

        assertThat(model.hasRows()).isFalse();
        assertThat(model.getRequestTime()).isEqualTo(ACCEPT_TIME);
    }

    private SpanBo newRootQueueSpan() {
        SpanBo span = newSpan();
        span.setParentSpanId(-1);
        span.setServiceType(QUEUE_TYPE.getCode());
        return span;
    }

    @Test
    void buildRootQueueSpanUsesTheAcceptorHostAsTheQueueNode() {
        SpanBo span = newRootQueueSpan();
        span.setAcceptorHost("broker:9092");
        span.setRemoteAddr("broker:9092");

        ApplicationMapModel model = builder.build(span);

        final Vertex self = selfVertex(span);
        final Vertex queue = Vertex.of(self.serviceUid(), "broker:9092", QUEUE_TYPE);
        assertThat(model.getOutLinks()).containsExactly(new OutLinkRow(queue, self, "_", 100, false));
        assertThat(model.getInLinks()).containsExactly(new InLinkRow(self, queue, "_", 100, false));
        assertThat(model.getResponseTimes()).hasSize(1);
    }

    @Test
    void buildRootQueueSpanWithoutAcceptorHostFallsBackToTheEndPoint() {
        // a hand-written consumer span: the topic in endPoint, no broker in acceptorHost/remoteAddr
        SpanBo span = newRootQueueSpan();
        span.setEndPoint("ivs-snapshot");

        ApplicationMapModel model = builder.build(span);

        final Vertex self = selfVertex(span);
        final Vertex queue = Vertex.of(self.serviceUid(), "ivs-snapshot", QUEUE_TYPE);
        assertThat(model.getOutLinks()).containsExactly(new OutLinkRow(queue, self, "_", 100, false));
        assertThat(model.getInLinks()).containsExactly(new InLinkRow(self, queue, "_", 100, false));
        assertThat(model.getResponseTimes()).hasSize(1);
    }

    @Test
    void buildRootQueueSpanWithoutAnyHostFallsBackToUnknown() {
        SpanBo span = newRootQueueSpan();
        span.setEndPoint(null);
        span.addSpanEvent(newRpcEvent());

        ApplicationMapModel model = builder.build(span);

        final Vertex self = selfVertex(span);
        final Vertex queue = Vertex.of(self.serviceUid(), "Unknown", QUEUE_TYPE);
        final Vertex dest = Vertex.of(self.serviceUid(), "dest", RPC_TYPE);
        // the queue link is kept under the Unknown node and the span events still contribute their links
        assertThat(model.getOutLinks()).containsExactly(
                new OutLinkRow(queue, self, "_", 100, false),
                new OutLinkRow(self, dest, "dest:8080", 20, false));
        assertThat(model.getInLinks()).containsExactly(
                new InLinkRow(self, queue, "_", 100, false),
                new InLinkRow(dest, self, null, 20, false));
        assertThat(model.getResponseTimes()).hasSize(1);
    }
}
