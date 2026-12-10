/*
 * Copyright 2023 NAVER Corp.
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
 *
 */

package com.navercorp.pinpoint.web.applicationmap.map;

import com.navercorp.pinpoint.applicationmap.rawdata.LinkDataDuplexMap;
import com.navercorp.pinpoint.common.server.bo.AnnotationBo;
import com.navercorp.pinpoint.common.server.bo.ApplicationFactory;
import com.navercorp.pinpoint.common.server.bo.ExceptionInfo;
import com.navercorp.pinpoint.common.server.bo.LocalAsyncIdBo;
import com.navercorp.pinpoint.common.server.bo.SpanBo;
import com.navercorp.pinpoint.common.server.bo.SpanChunkBo;
import com.navercorp.pinpoint.common.server.bo.SpanEventBo;
import com.navercorp.pinpoint.common.server.bo.SpanOwner;
import com.navercorp.pinpoint.common.server.bo.TraceSourceType;
import com.navercorp.pinpoint.common.server.trace.OtelServerTraceId;
import com.navercorp.pinpoint.common.server.util.UserNodeUtils;
import com.navercorp.pinpoint.common.timeseries.time.Range;
import com.navercorp.pinpoint.common.timeseries.window.TimeWindow;
import com.navercorp.pinpoint.common.trace.AnnotationKey;
import com.navercorp.pinpoint.common.trace.ServiceType;
import com.navercorp.pinpoint.common.trace.ServiceTypeFactory;
import com.navercorp.pinpoint.common.trace.ServiceTypeProperty;
import com.navercorp.pinpoint.applicationmap.histogram.Histogram;
import com.navercorp.pinpoint.applicationmap.histogram.TimeHistogram;
import com.navercorp.pinpoint.applicationmap.rawdata.LinkCallData;
import com.navercorp.pinpoint.io.SpanVersion;
import com.navercorp.pinpoint.loader.service.ServiceTypeRegistryService;
import com.navercorp.pinpoint.web.TestTraceUtils;
import com.navercorp.pinpoint.applicationmap.link.LinkKey;
import com.navercorp.pinpoint.applicationmap.rawdata.LinkData;
import com.navercorp.pinpoint.applicationmap.rawdata.LinkDataMap;
import com.navercorp.pinpoint.service.component.DefaultApplicationFactory;
import com.navercorp.pinpoint.service.service.ServiceModelResolver;
import com.navercorp.pinpoint.web.util.ServiceTypeRegistryMockFactory;
import com.navercorp.pinpoint.common.server.bo.Application;
import com.navercorp.pinpoint.web.vo.ResponseHistograms;
import com.navercorp.pinpoint.applicationmap.vo.ResponseTime;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * @author HyunGil Jeong
 */
@ExtendWith(MockitoExtension.class)
public class FilteredMapBuilderTest {

    private static final Random RANDOM = new Random();

    // Mocked
    private final ServiceTypeRegistryService registry = TestTraceUtils.mockServiceTypeRegistryService();

    private ApplicationFactory applicationFactory;

    @BeforeEach
    public void setUp() {
        this.applicationFactory = new DefaultApplicationFactory(registry, mock(ServiceModelResolver.class));
    }

    /**
     * USER -> ROOT_APP -> APP_A -> CACHE
     */
    @Test
    public void twoTier() {
        // Given
        final Range range = Range.between(1, 200000);
        TimeWindow timeWindow = new TimeWindow(range);
        final FilteredMapBuilder builder = new FilteredMapBuilder(applicationFactory, registry, timeWindow);

        // root app span
        long rootSpanId = RANDOM.nextLong();
        long rootSpanStartTime = 1000L;
        long rootSpanCollectorAcceptTime = 1210L;
        int rootSpanElapsed = 200;
        SpanBo rootSpan = new TestTraceUtils.SpanBuilder("ROOT_APP", "root-agent")
                .spanId(rootSpanId)
                .startTime(rootSpanStartTime)
                .collectorAcceptTime(rootSpanCollectorAcceptTime)
                .elapsed(rootSpanElapsed)
                .build();
        // app A span
        long appASpanId = RANDOM.nextLong();
        long appASpanStartTime = 1020L;
        long appASpanCollectorAcceptTime = 1090L;
        int appASpanElapsed = 160;
        SpanBo appASpan = new TestTraceUtils.SpanBuilder("APP_A", "app-a")
                .spanId(appASpanId)
                .parentSpan(rootSpan)
                .startTime(appASpanStartTime)
                .collectorAcceptTime(appASpanCollectorAcceptTime)
                .elapsed(appASpanElapsed)
                .build();
        // root app -> app A rpc span event
        SpanEventBo rootRpcSpanEvent = new TestTraceUtils.RpcSpanEventBuilder("www.foo.com/bar", 10, 190)
                .nextSpanId(appASpanId)
                .build();
        rootSpan.addSpanEvent(rootRpcSpanEvent);
        // app A -> cache span event
        int cacheStartElapsed = 20;
        int cacheEndElapsed = 130;
        SpanEventBo appACacheSpanEvent = new TestTraceUtils.CacheSpanEventBuilder("CacheName", "1.1.1.1", cacheStartElapsed, cacheEndElapsed).build();
        appASpan.addSpanEvent(appACacheSpanEvent);

        // When
        builder.addTransaction(List.of(rootSpan, appASpan));
        FilteredMap filteredMap = builder.build();

        // Then
        LinkDataDuplexMap linkDataDuplexMap = filteredMap.getLinkDataDuplexMap();
        LinkDataMap outLinkDataMap = linkDataDuplexMap.getOutLinkDataMap();
        assertOutLinkData(outLinkDataMap,
                newUserNode("ROOT_APP"), registry.findServiceType(TestTraceUtils.USER_TYPE_CODE),
                "ROOT_APP", registry.findServiceType(TestTraceUtils.TEST_STAND_ALONE_TYPE_CODE));
        assertOutLinkData(outLinkDataMap,
                "ROOT_APP", registry.findServiceType(TestTraceUtils.TEST_STAND_ALONE_TYPE_CODE),
                "www.foo.com/bar", registry.findServiceType(TestTraceUtils.RPC_TYPE_CODE));
        assertOutLinkData(outLinkDataMap,
                "APP_A", registry.findServiceType(TestTraceUtils.TEST_STAND_ALONE_TYPE_CODE),
                "CacheName", registry.findServiceType(TestTraceUtils.CACHE_TYPE_CODE));
        LinkDataMap inLinkDataMap = linkDataDuplexMap.getInLinkDataMap();
        assertInLinkData(inLinkDataMap,
                newUserNode("ROOT_APP"), registry.findServiceType(TestTraceUtils.USER_TYPE_CODE),
                "ROOT_APP", registry.findServiceType(TestTraceUtils.TEST_STAND_ALONE_TYPE_CODE));
        assertInLinkData(inLinkDataMap,
                "ROOT_APP", registry.findServiceType(TestTraceUtils.TEST_STAND_ALONE_TYPE_CODE),
                "APP_A", registry.findServiceType(TestTraceUtils.TEST_STAND_ALONE_TYPE_CODE));

        ResponseHistograms responseHistograms = filteredMap.getResponseHistograms();
        Application rootApplication = new Application("ROOT_APP", registry.findServiceType(TestTraceUtils.TEST_STAND_ALONE_TYPE_CODE));
        List<ResponseTime> rootAppResponseTimes = responseHistograms.getResponseTimeList(rootApplication);

        assertThat(rootAppResponseTimes).hasSize(1);

        Application applicationA = new Application("APP_A", registry.findServiceType(TestTraceUtils.TEST_STAND_ALONE_TYPE_CODE));
        List<ResponseTime> appAResponseTimes = responseHistograms.getResponseTimeList(applicationA);

        assertThat(appAResponseTimes).hasSize(1);
    }

    private String newUserNode(String nodeName) {
        return UserNodeUtils.newUserNodeName(nodeName, TestTraceUtils.TEST_STAND_ALONE_TYPE);
    }

    private void assertOutLinkData(LinkDataMap outLinkDataMap, String fromApplicationName, ServiceType fromServiceType, String toApplicationName, ServiceType toServiceType) {
        LinkKey linkKey = LinkKey.of(fromApplicationName, fromServiceType, toApplicationName, toServiceType);
        LinkData outLinkData = outLinkDataMap.getLinkData(linkKey);
        String assertMessage = String.format("%s[%s] to %s[%s] out link data does not exist", fromApplicationName, fromServiceType.getName(), toApplicationName, toServiceType.getName());
        Assertions.assertNotNull(outLinkData, assertMessage);
    }

    private void assertInLinkData(LinkDataMap inLinkDataMap, String fromApplicationName, ServiceType fromServiceType, String toApplicationName, ServiceType toServiceType) {
        LinkKey linkKey = LinkKey.of(fromApplicationName, fromServiceType, toApplicationName, toServiceType);
        LinkData inLinkData = inLinkDataMap.getLinkData(linkKey);
        String assertMessage = String.format("%s[%s] from %s[%s] in link data does not exist", toApplicationName, toServiceType.getName(), fromApplicationName, fromServiceType.getName());
        Assertions.assertNotNull(inLinkData, assertMessage);
    }

    // =======================================================================
    // OTel Span.Link → upstream/downstream link data across transactions
    // =======================================================================

    private static final String UPSTREAM_TRACE_ID = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String DOWNSTREAM_TRACE_ID = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    private static final long UPSTREAM_SPAN_ID = 100L;

    private static ServiceTypeRegistryService otelRegistry() {
        ServiceTypeRegistryMockFactory mockFactory = new ServiceTypeRegistryMockFactory();
        mockFactory.addServiceTypeMock(ServiceType.UNKNOWN);
        mockFactory.addServiceTypeMock(ServiceType.USER);
        mockFactory.addServiceTypeMock(ServiceType.OPENTELEMETRY_SERVER);
        mockFactory.addServiceTypeMock(ServiceType.OPENTELEMETRY_INTERNAL);
        return mockFactory.createMockServiceTypeRegistryService();
    }

    private static SpanBo otelRootSpan(String applicationName, String agentId, String traceIdHex, long spanId) {
        SpanOwner owner = new SpanOwner();
        owner.setAgentId(agentId);
        owner.setApplicationName(applicationName);
        SpanBo span = new SpanBo(TraceSourceType.OPENTELEMETRY, owner);
        span.setApplicationServiceType(ServiceType.OPENTELEMETRY_SERVER.getCode());
        span.setServiceType(ServiceType.OPENTELEMETRY_SERVER.getCode());
        span.setTransactionId(OtelServerTraceId.of(traceIdHex));
        span.setSpanId(spanId);
        span.setParentSpanId(-1);
        span.setTraceTime(0, 1000L, 100);
        span.setCollectorAcceptTime(1100L);
        return span;
    }

    // Raw collector wire shape of the OPENTELEMETRY_LINK annotation (spanId as decimal string)
    private static AnnotationBo linkAnnotation(String targetTraceIdHex, long targetSpanId) {
        return AnnotationBo.of(AnnotationKey.OPENTELEMETRY_LINK.getCode(),
                "{\"traceId\":\"" + targetTraceIdHex + "\",\"spanId\":\"" + targetSpanId + "\"}");
    }

    private static SpanEventBo linkSpanEvent(String targetTraceIdHex, long targetSpanId) {
        SpanEventBo event = new SpanEventBo();
        event.setServiceType(ServiceType.OPENTELEMETRY_INTERNAL.getCode());
        event.addAnnotation(linkAnnotation(targetTraceIdHex, targetSpanId));
        return event;
    }

    private void assertOtelLinkData(FilteredMap filteredMap) {
        LinkDataDuplexMap linkDataDuplexMap = filteredMap.getLinkDataDuplexMap();
        LinkKey linkKey = LinkKey.of("APP_UP", ServiceType.OPENTELEMETRY_SERVER, "APP_DOWN", ServiceType.OPENTELEMETRY_SERVER);
        Assertions.assertNotNull(linkDataDuplexMap.getOutLinkDataMap().getLinkData(linkKey),
                "APP_UP -> APP_DOWN OTel link source data does not exist");
        Assertions.assertNotNull(linkDataDuplexMap.getInLinkDataMap().getLinkData(linkKey),
                "APP_UP -> APP_DOWN OTel link target data does not exist");
    }

    private FilteredMap buildOtelLinkMap(SpanBo upstream, SpanBo downstream) {
        TimeWindow timeWindow = new TimeWindow(Range.between(1, 200000));
        ServiceTypeRegistryService otelRegistry = otelRegistry();
        ApplicationFactory otelApplicationFactory = new DefaultApplicationFactory(otelRegistry, mock(ServiceModelResolver.class));
        FilteredMapBuilder builder = new FilteredMapBuilder(otelApplicationFactory, otelRegistry, timeWindow);
        builder.addTransactions(List.of(List.of(upstream), List.of(downstream)));
        return builder.build();
    }

    @Test
    public void otelLink_onDownstreamSpan() {
        SpanBo upstream = otelRootSpan("APP_UP", "agent-up", UPSTREAM_TRACE_ID, UPSTREAM_SPAN_ID);
        SpanBo downstream = otelRootSpan("APP_DOWN", "agent-down", DOWNSTREAM_TRACE_ID, 200L);
        downstream.addAnnotation(linkAnnotation(UPSTREAM_TRACE_ID, UPSTREAM_SPAN_ID));

        assertOtelLinkData(buildOtelLinkMap(upstream, downstream));
    }

    @Test
    public void otelLink_onDownstreamSpanEvent() {
        // link carried by an OTel sub-span (child SpanEvent) — e.g. exporters that attach
        // cross-trace links to child spans only; must index to the owning SpanBo
        SpanBo upstream = otelRootSpan("APP_UP", "agent-up", UPSTREAM_TRACE_ID, UPSTREAM_SPAN_ID);
        SpanBo downstream = otelRootSpan("APP_DOWN", "agent-down", DOWNSTREAM_TRACE_ID, 200L);
        downstream.addSpanEvent(linkSpanEvent(UPSTREAM_TRACE_ID, UPSTREAM_SPAN_ID));

        assertOtelLinkData(buildOtelLinkMap(upstream, downstream));
    }

    @Test
    public void otelLink_onDownstreamSpanChunkEvent() {
        // split arrival: the link-bearing sub-span was stored as an orphan SpanChunk
        SpanBo upstream = otelRootSpan("APP_UP", "agent-up", UPSTREAM_TRACE_ID, UPSTREAM_SPAN_ID);
        SpanBo downstream = otelRootSpan("APP_DOWN", "agent-down", DOWNSTREAM_TRACE_ID, 200L);
        SpanChunkBo chunk = new SpanChunkBo(TraceSourceType.OPENTELEMETRY);
        chunk.addSpanEventBoList(List.of(linkSpanEvent(UPSTREAM_TRACE_ID, UPSTREAM_SPAN_ID)));
        downstream.addSpanChunkBo(chunk);

        assertOtelLinkData(buildOtelLinkMap(upstream, downstream));
    }

    // =======================================================================
    // LLM calls: added once, on the span event that completes the call, with the elapsed time and the status of the
    // call, as the collector records the call's link (LlmCallCompletion)
    // =======================================================================

    private static final ServiceType OPENAI = ServiceTypeFactory.of(3100, "OPENAI",
            ServiceTypeProperty.TERMINAL, ServiceTypeProperty.RECORD_STATISTICS, ServiceTypeProperty.INCLUDE_DESTINATION_ID);
    private static final ServiceType OPENAI_INTERNAL = ServiceTypeFactory.of(3101, "OPENAI_INTERNAL", "OPENAI");
    private static final String LLM_DESTINATION = "api.openai.com";
    private static final long LLM_SPAN_START = 1000L;

    private static ServiceTypeRegistryService llmRegistry() {
        ServiceTypeRegistryMockFactory mockFactory = new ServiceTypeRegistryMockFactory();
        mockFactory.addServiceTypeMock(ServiceType.UNKNOWN);
        mockFactory.addServiceTypeMock(ServiceType.USER);
        mockFactory.addServiceTypeMock(ServiceType.TEST_STAND_ALONE);
        mockFactory.addServiceTypeMock(TestTraceUtils.CACHE_TYPE_CODE, TestTraceUtils.CACHE_TYPE_NAME,
                ServiceTypeProperty.TERMINAL, ServiceTypeProperty.INCLUDE_DESTINATION_ID, ServiceTypeProperty.RECORD_STATISTICS);
        mockFactory.addServiceTypeMock(TestTraceUtils.RPC_TYPE_CODE, TestTraceUtils.RPC_TYPE_NAME, ServiceTypeProperty.RECORD_STATISTICS);
        mockFactory.addServiceTypeMock(ServiceType.ASYNC);
        mockFactory.addServiceTypeMock(ServiceType.INTERNAL_METHOD);
        mockFactory.addServiceTypeMock(OPENAI);
        mockFactory.addServiceTypeMock(OPENAI_INTERNAL);
        return mockFactory.createMockServiceTypeRegistryService();
    }

    private static SpanEventBo newLlmEvent(ServiceType type, int startElapsed, int endElapsed, AnnotationBo... annotations) {
        SpanEventBo event = new SpanEventBo();
        event.setServiceType(type.getCode());
        event.setDestinationId(LLM_DESTINATION);
        event.setEndPoint(LLM_DESTINATION + ":443");
        event.setStartElapsed(startElapsed);
        event.setEndElapsed(endElapsed);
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

    private static SpanBo newLlmSpan() {
        return new TestTraceUtils.SpanBuilder("APP_A", "app-a")
                .spanId(RANDOM.nextLong())
                .startTime(LLM_SPAN_START)
                .collectorAcceptTime(LLM_SPAN_START + 9100)
                .elapsed(9000)
                .build();
    }

    private static SpanChunkBo newLlmSpanChunk(long keyTime, SpanEventBo... events) {
        SpanChunkBo spanChunk = new SpanChunkBo();
        spanChunk.getSpanOwner().setAgentId("app-a");
        spanChunk.getSpanOwner().setApplicationName("APP_A");
        spanChunk.setTraceTime(SpanVersion.TRACE_V2, keyTime);
        spanChunk.addSpanEventBoList(List.of(events));
        return spanChunk;
    }

    private static FilteredMap buildLlmMap(ServiceTypeRegistryService registry, TimeWindow timeWindow, SpanBo span) {
        ApplicationFactory factory = new DefaultApplicationFactory(registry, mock(ServiceModelResolver.class));
        return new FilteredMapBuilder(factory, registry, timeWindow)
                .addTransaction(List.of(span))
                .build();
    }

    private static LinkData llmLinkData(FilteredMap filteredMap, String toApplicationName) {
        LinkKey linkKey = LinkKey.of("APP_A", ServiceType.TEST_STAND_ALONE, toApplicationName, OPENAI);
        return filteredMap.getLinkDataDuplexMap().getOutLinkDataMap().getLinkData(linkKey);
    }

    private static Histogram histogram(LinkData linkData) {
        List<TimeHistogram> timeHistograms = linkData.getLinkCallDataMap().getLinkDataList().stream()
                .flatMap(callData -> callData.getTimeHistogram().stream())
                .toList();
        return Histogram.sumOf(OPENAI, timeHistograms);
    }

    @Test
    public void llmCallsAreAddedOnceOnTheEventThatCompletesThem() {
        SpanBo span = newLlmSpan();
        // synchronous: the request event spans the call
        span.addSpanEvent(newLlmEvent(OPENAI, 10, 800, provider(), status("completed")));
        // stream read on the caller's thread: the request event covers the response headers, the completion event
        // ends the call 6 s after the request
        span.addSpanEvent(newLlmEvent(OPENAI, 900, 300));
        span.addSpanEvent(newLlmEvent(OPENAI_INTERNAL, 6900, 1, provider(), status("completed"), duration(6.0)));
        // a stream that is not observed: recorded on its request event, without a status
        span.addSpanEvent(newLlmEvent(OPENAI, 7000, 200, provider()));
        // asynchronous: the request event ends when the future is returned, the completion event is in a span chunk
        span.addSpanEvent(newLlmEvent(OPENAI, 7300, 0));
        span.addSpanChunkBo(newLlmSpanChunk(LLM_SPAN_START + 9500,
                newLlmEvent(OPENAI_INTERNAL, 0, 1, provider(), status("completed"), duration(2.345))));

        FilteredMap filteredMap = buildLlmMap(llmRegistry(), new TimeWindow(Range.between(1, 200000)), span);

        Histogram histogram = histogram(llmLinkData(filteredMap, LLM_DESTINATION));
        assertThat(histogram.getTotalCount()).isEqualTo(4);
        // 800 ms, 200 ms and 2345 ms; the stream's 6 s
        assertThat(histogram.getFastCount()).isEqualTo(3);
        assertThat(histogram.getNormalCount()).isEqualTo(1);
        assertThat(histogram.getTotalErrorCount()).isZero();
        // no node of the completion event's own type
        assertThat(filteredMap.getLinkDataDuplexMap().getOutLinkDataMap().getLinkDataList())
                .extracting(linkData -> linkData.getToApplication().getServiceType())
                .doesNotContain(OPENAI_INTERNAL);
    }

    @Test
    public void llmCallFailuresAreErrors() {
        SpanBo span = newLlmSpan();
        SpanEventBo synchronousFailure = newLlmEvent(OPENAI, 10, 150, provider(), status("error"));
        synchronousFailure.setExceptionInfo(new ExceptionInfo(7, "429"));
        span.addSpanEvent(synchronousFailure);
        // the future failed: an error status, no exception on the completion event
        span.addSpanEvent(newLlmEvent(OPENAI, 300, 0));
        span.addSpanChunkBo(newLlmSpanChunk(LLM_SPAN_START + 2000,
                newLlmEvent(OPENAI_INTERNAL, 0, 1, provider(), status("error"), duration(0.75))));

        FilteredMap filteredMap = buildLlmMap(llmRegistry(), new TimeWindow(Range.between(1, 200000)), span);

        Histogram histogram = histogram(llmLinkData(filteredMap, LLM_DESTINATION));
        assertThat(histogram.getTotalCount()).isEqualTo(2);
        assertThat(histogram.getFastErrorCount()).isEqualTo(2);
    }

    @Test
    public void llmCompletionEventInASpanChunkIsAddedAtItsOwnTime() {
        final long chunkKeyTime = LLM_SPAN_START + 130_000;
        SpanBo span = newLlmSpan();
        span.addSpanEvent(newLlmEvent(OPENAI, 10, 0));
        // a client whose base URL has no host records no destination
        SpanEventBo completion = newLlmEvent(OPENAI_INTERNAL, 40, 1, provider(), status("completed"), duration(1.0));
        completion.setDestinationId(null);
        span.addSpanChunkBo(newLlmSpanChunk(chunkKeyTime, completion));
        TimeWindow timeWindow = new TimeWindow(Range.between(1, 200000));

        FilteredMap filteredMap = buildLlmMap(llmRegistry(), timeWindow, span);

        LinkData linkData = llmLinkData(filteredMap, "UNKNOWN_LLM");
        assertThat(histogram(linkData).getTotalCount()).isEqualTo(1);
        final long eventTime = timeWindow.refineTimestamp(chunkKeyTime + 40);
        assertThat(eventTime).isNotEqualTo(timeWindow.refineTimestamp(LLM_SPAN_START + 40));
        assertThat(linkData.getLinkCallDataMap().getLinkDataList())
                .flatExtracting(LinkCallData::getTimeHistogram)
                .extracting(TimeHistogram::getTimeStamp)
                .containsExactly(eventTime);
    }

    // the HTTP request that carries an LLM call is an RPC event under the event of the call: with no agent at the
    // endpoint, it is left out instead of becoming an UNKNOWN node beside the LLM node

    private static SpanEventBo atDepth(SpanEventBo event, int depth) {
        event.setDepth(depth);
        return event;
    }

    private static SpanEventBo newHttpEvent(String host, int startElapsed, int endElapsed, int depth, long nextSpanId) {
        SpanEventBo event = new TestTraceUtils.RpcSpanEventBuilder(host, startElapsed, endElapsed)
                .nextSpanId(nextSpanId)
                .build();
        return atDepth(event, depth);
    }

    private static LinkData sourceLinkData(FilteredMap filteredMap, String toApplicationName, ServiceType toServiceType) {
        LinkKey linkKey = LinkKey.of("APP_A", ServiceType.TEST_STAND_ALONE, toApplicationName, toServiceType);
        return filteredMap.getLinkDataDuplexMap().getOutLinkDataMap().getLinkData(linkKey);
    }

    private static List<ServiceType> sourceLinkTypes(FilteredMap filteredMap) {
        return filteredMap.getLinkDataDuplexMap().getOutLinkDataMap().getLinkDataList().stream()
                .map(linkData -> linkData.getToApplication().getServiceType())
                .toList();
    }

    @Test
    public void httpRequestsOfAnLlmCall_areLeftOut() {
        SpanBo span = newLlmSpan();
        span.addSpanEvent(atDepth(newLlmEvent(OPENAI, 10, 800, provider(), status("completed")), 1));
        // the HTTP client of the SDK
        span.addSpanEvent(newHttpEvent(LLM_DESTINATION, 20, 700, 2, 1001L));
        // an OTLP HTTP span writes server.port
        span.addSpanEvent(newHttpEvent(LLM_DESTINATION + ":443", 30, 600, 3, 1002L));

        FilteredMap filteredMap = buildLlmMap(llmRegistry(), new TimeWindow(Range.between(1, 200000)), span);

        assertThat(histogram(llmLinkData(filteredMap, LLM_DESTINATION)).getTotalCount()).isEqualTo(1);
        assertThat(sourceLinkTypes(filteredMap))
                .doesNotContain(ServiceType.UNKNOWN)
                .noneMatch(ServiceType::isRpcClient);
    }

    @Test
    public void httpRequestOfAnLlmCall_toAnAgent_isLinkedToItsApplication() {
        final long gatewaySpanId = 2001L;
        SpanBo span = newLlmSpan();
        span.addSpanEvent(atDepth(newLlmEvent(OPENAI, 10, 800, provider(), status("completed")), 1));
        span.addSpanEvent(newHttpEvent(LLM_DESTINATION, 20, 700, 2, gatewaySpanId));
        SpanBo gatewaySpan = new TestTraceUtils.SpanBuilder("LLM_GATEWAY", "gateway")
                .spanId(gatewaySpanId)
                .parentSpan(span)
                .startTime(LLM_SPAN_START + 30)
                .collectorAcceptTime(LLM_SPAN_START + 700)
                .elapsed(650)
                .build();
        ServiceTypeRegistryService llmRegistry = llmRegistry();
        ApplicationFactory factory = new DefaultApplicationFactory(llmRegistry, mock(ServiceModelResolver.class));

        FilteredMap filteredMap = new FilteredMapBuilder(factory, llmRegistry, new TimeWindow(Range.between(1, 200000)))
                .addTransaction(List.of(span, gatewaySpan))
                .build();

        assertThat(llmLinkData(filteredMap, LLM_DESTINATION)).isNotNull();
        assertThat(sourceLinkData(filteredMap, LLM_DESTINATION, llmRegistry.findServiceType(TestTraceUtils.RPC_TYPE_CODE))).isNotNull();
        assertThat(sourceLinkTypes(filteredMap)).doesNotContain(ServiceType.UNKNOWN);
    }

    @Test
    public void httpRequestsThatDoNotCarryAnLlmCall_areUnknown() {
        SpanBo span = newLlmSpan();
        span.addSpanEvent(atDepth(newLlmEvent(OPENAI, 10, 800, provider(), status("completed")), 1));
        // under the call, to another host: the token request of a cloud credential
        span.addSpanEvent(newHttpEvent("oauth2.googleapis.com", 20, 100, 2, 1001L));
        // after the call: the application's own request to the host of the LLM endpoint
        span.addSpanEvent(newHttpEvent(LLM_DESTINATION, 900, 100, 1, 1002L));
        // an asynchronous call: an HTTP request in a span chunk is not under the request event in the span
        span.addSpanEvent(atDepth(newLlmEvent(OPENAI, 1100, 0), 1));
        span.addSpanChunkBo(newLlmSpanChunk(LLM_SPAN_START + 1200,
                newHttpEvent(LLM_DESTINATION, 0, 300, 2, 1003L)));

        FilteredMap filteredMap = buildLlmMap(llmRegistry(), new TimeWindow(Range.between(1, 200000)), span);

        assertThat(sourceLinkData(filteredMap, "oauth2.googleapis.com", ServiceType.UNKNOWN).getTotalCount()).isEqualTo(1);
        assertThat(sourceLinkData(filteredMap, LLM_DESTINATION, ServiceType.UNKNOWN).getTotalCount()).isEqualTo(2);
    }

    private static SpanEventBo newEvent(ServiceType type, int startElapsed, int endElapsed, int depth) {
        SpanEventBo event = new SpanEventBo();
        event.setServiceType(type.getCode());
        event.setStartElapsed(startElapsed);
        event.setEndElapsed(endElapsed);
        return atDepth(event, depth);
    }

    private static SpanEventBo withNextAsyncId(SpanEventBo event, int nextAsyncId) {
        event.setNextAsyncId(nextAsyncId);
        return event;
    }

    private static SpanChunkBo newAsyncSpanChunk(long keyTime, int asyncId, int sequence, SpanEventBo... events) {
        SpanChunkBo spanChunk = newLlmSpanChunk(keyTime, events);
        spanChunk.setLocalAsyncId(new LocalAsyncIdBo(asyncId, sequence));
        return spanChunk;
    }

    @Test
    public void httpRequestOfAnAsynchronousLlmCall_isLeftOut() {
        SpanBo span = newLlmSpan();
        // the request event, whose context the SDK's HTTP send and the completion continue
        span.addSpanEvent(withNextAsyncId(atDepth(newLlmEvent(OPENAI, 10, 5), 1), 10));
        // an asynchronous call of the application itself, to the host of the LLM endpoint
        span.addSpanEvent(withNextAsyncId(newEvent(ServiceType.INTERNAL_METHOD, 20, 5, 1), 20));
        // the HTTP client's dispatch, made in the chunk of the SDK's HTTP send: listed before that chunk
        span.addSpanChunkBo(newAsyncSpanChunk(LLM_SPAN_START + 40, 11, 1,
                newEvent(ServiceType.ASYNC, 0, 100, 1),
                newEvent(ServiceType.INTERNAL_METHOD, 0, 100, 2),
                newHttpEvent(LLM_DESTINATION, 0, 100, 3, 1001L)));
        // the SDK's HTTP send on its own thread
        span.addSpanChunkBo(newAsyncSpanChunk(LLM_SPAN_START + 30, 10, 1,
                newEvent(ServiceType.ASYNC, 0, 1, 1),
                newEvent(OPENAI_INTERNAL, 0, 1, 2),
                withNextAsyncId(newEvent(ServiceType.INTERNAL_METHOD, 0, 1, 3), 11)));
        // the completion
        span.addSpanChunkBo(newAsyncSpanChunk(LLM_SPAN_START + 150, 10, 2,
                newEvent(ServiceType.ASYNC, 0, 1, 1),
                atDepth(newLlmEvent(OPENAI_INTERNAL, 0, 1, provider(), status("completed"), duration(0.14)), 2)));
        span.addSpanChunkBo(newAsyncSpanChunk(LLM_SPAN_START + 60, 20, 1,
                newEvent(ServiceType.ASYNC, 0, 30, 1),
                newHttpEvent(LLM_DESTINATION, 0, 30, 2, 1002L)));

        FilteredMap filteredMap = buildLlmMap(llmRegistry(), new TimeWindow(Range.between(1, 200000)), span);

        assertThat(histogram(llmLinkData(filteredMap, LLM_DESTINATION)).getTotalCount()).isEqualTo(1);
        // only the application's own request
        assertThat(sourceLinkData(filteredMap, LLM_DESTINATION, ServiceType.UNKNOWN).getTotalCount()).isEqualTo(1);
    }

    /**
     * ROOT_APP -> APP_A, CacheName and an RPC without an acceptor, all called asynchronously: span chunk events
     */
    @Test
    public void spanChunkEventsAreAddedAtTheTimeOfTheirChunk() {
        final TimeWindow timeWindow = new TimeWindow(Range.between(1, 200000));
        final FilteredMapBuilder builder = new FilteredMapBuilder(applicationFactory, registry, timeWindow);
        final long rootSpanStartTime = 1000L;
        final long chunkKeyTime = rootSpanStartTime + 130_000;
        SpanBo rootSpan = new TestTraceUtils.SpanBuilder("ROOT_APP", "root-agent")
                .spanId(RANDOM.nextLong())
                .startTime(rootSpanStartTime)
                .collectorAcceptTime(rootSpanStartTime + 200)
                .elapsed(200)
                .build();
        long appASpanId = RANDOM.nextLong();
        SpanBo appASpan = new TestTraceUtils.SpanBuilder("APP_A", "app-a")
                .spanId(appASpanId)
                .parentSpan(rootSpan)
                .startTime(chunkKeyTime + 20)
                .collectorAcceptTime(chunkKeyTime + 200)
                .elapsed(100)
                .build();
        SpanChunkBo spanChunk = new SpanChunkBo();
        spanChunk.getSpanOwner().setAgentId("root-agent");
        spanChunk.getSpanOwner().setApplicationName("ROOT_APP");
        spanChunk.setTraceTime(SpanVersion.TRACE_V2, chunkKeyTime);
        spanChunk.addSpanEventBoList(List.of(
                new TestTraceUtils.RpcSpanEventBuilder("www.foo.com/bar", 10, 150).nextSpanId(appASpanId).build(),
                new TestTraceUtils.CacheSpanEventBuilder("CacheName", "1.1.1.1", 20, 130).build(),
                new TestTraceUtils.RpcSpanEventBuilder("www.no-agent.com/bar", 30, 60).nextSpanId(RANDOM.nextLong()).build()));
        rootSpan.addSpanChunkBo(spanChunk);

        builder.addTransaction(List.of(rootSpan, appASpan));
        LinkDataMap sourceLinkDataMap = builder.build().getLinkDataDuplexMap().getOutLinkDataMap();

        final ServiceType rootType = registry.findServiceType(TestTraceUtils.TEST_STAND_ALONE_TYPE_CODE);
        // the acceptor of an asynchronous RPC is found as for a synchronous one
        assertLinkTime(sourceLinkDataMap, rootType, "www.foo.com/bar", registry.findServiceType(TestTraceUtils.RPC_TYPE_CODE),
                timeWindow.refineTimestamp(chunkKeyTime + 10));
        assertLinkTime(sourceLinkDataMap, rootType, "CacheName", registry.findServiceType(TestTraceUtils.CACHE_TYPE_CODE),
                timeWindow.refineTimestamp(chunkKeyTime + 20));
        assertLinkTime(sourceLinkDataMap, rootType, "www.no-agent.com/bar", ServiceType.UNKNOWN,
                timeWindow.refineTimestamp(chunkKeyTime + 30));
        assertThat(timeWindow.refineTimestamp(chunkKeyTime + 20)).isNotEqualTo(timeWindow.refineTimestamp(rootSpanStartTime + 20));
    }

    private static void assertLinkTime(LinkDataMap linkDataMap, ServiceType fromServiceType,
                                       String toApplicationName, ServiceType toServiceType, long timestamp) {
        LinkData linkData = linkDataMap.getLinkData(LinkKey.of("ROOT_APP", fromServiceType, toApplicationName, toServiceType));
        assertThat(linkData).as(toApplicationName).isNotNull();
        assertThat(linkData.getLinkCallDataMap().getLinkDataList())
                .flatExtracting(LinkCallData::getTimeHistogram)
                .extracting(TimeHistogram::getTimeStamp)
                .as(toApplicationName)
                .containsExactly(timestamp);
    }
}
