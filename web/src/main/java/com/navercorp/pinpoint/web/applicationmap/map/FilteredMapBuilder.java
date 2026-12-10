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
import com.navercorp.pinpoint.common.server.bo.BasicSpan;
import com.navercorp.pinpoint.common.server.bo.LocalAsyncIdBo;
import com.navercorp.pinpoint.common.server.bo.SpanBo;
import com.navercorp.pinpoint.common.server.bo.SpanChunkBo;
import com.navercorp.pinpoint.common.server.bo.SpanEventBo;
import com.navercorp.pinpoint.common.server.bo.TraceSourceType;
import com.navercorp.pinpoint.common.server.trace.LlmCallCompletion;
import com.navercorp.pinpoint.common.server.trace.ServerTraceId;
import com.navercorp.pinpoint.common.server.util.UserNodeUtils;
import com.navercorp.pinpoint.common.timeseries.window.TimeWindow;
import com.navercorp.pinpoint.common.trace.AnnotationKey;
import com.navercorp.pinpoint.common.trace.HistogramSchema;
import com.navercorp.pinpoint.common.trace.HistogramSlot;
import com.navercorp.pinpoint.common.trace.ServiceType;
import com.navercorp.pinpoint.common.util.CollectionUtils;
import com.navercorp.pinpoint.loader.service.ServiceTypeRegistryService;
import com.navercorp.pinpoint.applicationmap.rawdata.LinkDataMap;
import com.navercorp.pinpoint.web.filter.visitor.SpanAcceptor;
import com.navercorp.pinpoint.web.filter.visitor.SpanReader;
import com.navercorp.pinpoint.web.filter.visitor.SpanVisitor;
import com.navercorp.pinpoint.web.scatter.vo.Dot;
import com.navercorp.pinpoint.web.security.ServerMapDataFilter;
import com.navercorp.pinpoint.web.service.DotExtractor;
import com.navercorp.pinpoint.web.util.OpenTelemetryAnnotationValueUtils;
import com.navercorp.pinpoint.web.util.OtelLinkValue;
import com.navercorp.pinpoint.web.util.OtelLinkValueSerde;
import com.navercorp.pinpoint.common.server.bo.Application;
import com.navercorp.pinpoint.web.vo.ResponseHistograms;
import com.navercorp.pinpoint.common.server.uid.Service;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * @author HyunGil Jeong
 */
public class FilteredMapBuilder {

    private final Logger logger = LogManager.getLogger(this.getClass());

    // the next async id of a span event that made no asynchronous call (SpanEventBo)
    private static final int NO_ASYNC_ID = -1;

    private final ApplicationFactory applicationFactory;

    private final ServiceTypeRegistryService registry;

    private final TimeWindow timeWindow;

    private final LinkDataMap outLinkDataMap;
    private final LinkDataMap inLinkDataMap;

    private final ResponseHistograms.Builder responseHistogramsBuilder;

    private final DotExtractor dotExtractor;

    // @Nullable
    private ServerMapDataFilter serverMapDataFilter;

    // alias cache keyed by endpoint only; not service-aware (ALIAS is deprecated)
    private final Map<String, Application> applicationHashMap = new HashMap<>();

    public FilteredMapBuilder(ApplicationFactory applicationFactory, ServiceTypeRegistryService registry, TimeWindow timeWindow) {
        this.applicationFactory = Objects.requireNonNull(applicationFactory, "applicationFactory");
        this.registry = Objects.requireNonNull(registry, "registry");

        this.timeWindow = Objects.requireNonNull(timeWindow, "timeWindow");
        this.outLinkDataMap = new LinkDataMap();
        this.inLinkDataMap = new LinkDataMap();
        this.responseHistogramsBuilder = new ResponseHistograms.Builder(timeWindow);
        this.dotExtractor = new DotExtractor();
    }

    public FilteredMapBuilder serverMapDataFilter(ServerMapDataFilter serverMapDataFilter) {
        this.serverMapDataFilter = serverMapDataFilter;
        return this;
    }

    public FilteredMapBuilder addTransactions(List<List<SpanBo>> transactionList) {
        final MultiValueMap<TraceSpanKey, SpanBo> otelLinkIndex = buildOtelLinkIndex(transactionList);
        for (List<SpanBo> transaction : transactionList) {
            addTransaction(transaction);
            addOtelLinksByUpstream(transaction, otelLinkIndex);
        }
        return this;
    }

    private MultiValueMap<TraceSpanKey, SpanBo> buildOtelLinkIndex(List<List<SpanBo>> transactionList) {
        final MultiValueMap<TraceSpanKey, SpanBo> index = new LinkedMultiValueMap<>();
        for (List<SpanBo> transaction : transactionList) {
            for (SpanBo host : transaction) {
                if (host.getTraceSourceType() != TraceSourceType.OPENTELEMETRY) {
                    continue;
                }
                // 1) Top-level OTel span carrying the Link annotation
                indexOtelLinks(host, host.getAnnotationBoList(), index);

                // 2) OTel sub-span(s) inside SpanEvents can carry links too — attribute them to
                //    the owning SpanBo, mirroring the upstream-side matchSpanEvents.
                indexSpanEventLinks(host, host.getSpanEventBoList(), index);
                for (SpanChunkBo chunk : host.getSpanChunkBoList()) {
                    indexSpanEventLinks(host, chunk.getSpanEventBoList(), index);
                }
            }
        }
        return index;
    }

    private void indexSpanEventLinks(SpanBo host, List<SpanEventBo> events, MultiValueMap<TraceSpanKey, SpanBo> index) {
        if (CollectionUtils.isEmpty(events)) {
            return;
        }
        for (SpanEventBo event : events) {
            indexOtelLinks(host, event.getAnnotationBoList(), index);
        }
    }

    private void indexOtelLinks(SpanBo host, List<AnnotationBo> annotationBoList, MultiValueMap<TraceSpanKey, SpanBo> index) {
        if (CollectionUtils.isEmpty(annotationBoList)) {
            return;
        }
        for (AnnotationBo annotation : annotationBoList) {
            if (annotation.getKey() != AnnotationKey.OPENTELEMETRY_LINK.getCode()) {
                continue;
            }
            final OtelLinkValue value = OtelLinkValueSerde.parse(annotation.getValue());
            if (value == null || value.traceId() == null || value.spanId() == null) {
                continue;
            }
            index.add(new TraceSpanKey(value.traceId(), value.spanId()), host);
        }
    }

    private void addOtelLinksByUpstream(List<SpanBo> transaction, MultiValueMap<TraceSpanKey, SpanBo> otelLinkIndex) {
        if (otelLinkIndex.isEmpty()) {
            return;
        }
        for (SpanBo upstream : transaction) {
            if (upstream.getTraceSourceType() != TraceSourceType.OPENTELEMETRY) {
                continue;
            }
            // 1) Top-level OTel span: compare SpanBo's spanId
            matchAndAddLink(upstream, upstream.getSpanId(), otelLinkIndex);

            // 2) OTel sub-span(s) inside SpanEvents: compare each event's OPENTELEMETRY_SPAN_ID
            matchSpanEvents(upstream, upstream.getSpanEventBoList(), otelLinkIndex);
            for (SpanChunkBo chunk : upstream.getSpanChunkBoList()) {
                matchSpanEvents(upstream, chunk.getSpanEventBoList(), otelLinkIndex);
            }
        }
    }

    private void matchSpanEvents(SpanBo host, List<SpanEventBo> events, MultiValueMap<TraceSpanKey, SpanBo> otelLinkIndex) {
        if (CollectionUtils.isEmpty(events)) {
            return;
        }
        for (SpanEventBo event : events) {
            final long otelSpanId = OpenTelemetryAnnotationValueUtils.getSpanId(event.getAnnotationBoList());
            if (otelSpanId == OpenTelemetryAnnotationValueUtils.DEFAULT_SPAN_ID) {
                continue;
            }
            matchAndAddLink(host, otelSpanId, otelLinkIndex);
        }
    }

    private void matchAndAddLink(SpanBo upstream, long candidateSpanId, MultiValueMap<TraceSpanKey, SpanBo> otelLinkIndex) {
        final List<SpanBo> downstreams = otelLinkIndex.get(
                new TraceSpanKey(upstream.getTransactionId(), candidateSpanId));
        if (CollectionUtils.isEmpty(downstreams)) {
            return;
        }
        for (SpanBo downstream : downstreams) {
            if (downstream == upstream) {
                continue;
            }
            addOtelLinkData(upstream, downstream);
        }
    }

    private void addOtelLinkData(SpanBo upstream, SpanBo downstream) {
        final Application src = applicationFactory.createApplication(
                getSpanService(upstream), upstream.getApplicationName(), upstream.getApplicationServiceType());
        final Application dst = applicationFactory.createApplication(
                getSpanService(downstream), downstream.getApplicationName(), downstream.getApplicationServiceType());
        final long timestamp = timeWindow.refineTimestamp(downstream.getCollectorAcceptTime());
        final short slotTime = getHistogramSlotTime(downstream, dst.getServiceType());

        outLinkDataMap.addLinkData(src, upstream.getAgentId(), dst, downstream.getAgentId(),
                timestamp, slotTime, 1);
        inLinkDataMap.addLinkData(src, upstream.getAgentId(), dst, downstream.getAgentId(),
                timestamp, slotTime, 1);
    }

    private record TraceSpanKey(ServerTraceId traceId, long spanId) {
    }

    public FilteredMapBuilder addTransaction(List<SpanBo> transaction) {
        final MultiValueMap<Long, SpanBo> transactionSpanMap = createTransactionSpanMap(transaction);

        for (SpanBo span : transaction) {
            final Application parentApplication = createParentApplication(span, transactionSpanMap);
            final Application spanApplication = getSpanApplication(span);

            // records the Span's response time statistics
            responseHistogramsBuilder.addHistogram(spanApplication, span, span.getCollectorAcceptTime());

            if (!spanApplication.getServiceType().isRecordStatistics() || spanApplication.getServiceType().isRpcClient()) {
                // span's serviceType is probably not set correctly
                logger.warn("invalid span application:{}", spanApplication);
                continue;
            }

            if (parentApplication.getServiceType().isUser()) {
                // Outbound data
                if (logger.isTraceEnabled()) {
                    logger.trace("span user:{} {} -> span:{} {}", parentApplication, span.getAgentId(), spanApplication, span.getAgentId());
                }
                addLinkData(outLinkDataMap, span, parentApplication, spanApplication);

                if (logger.isTraceEnabled()) {
                    logger.trace("span target user:{} {} -> span:{} {}", parentApplication, span.getAgentId(), spanApplication, span.getAgentId());
                }
                // Inbound data
                addLinkData(inLinkDataMap, span, parentApplication, spanApplication);
            } else {
                // Inbound data
                if (logger.isTraceEnabled()) {
                    logger.trace("span target parent:{} {} -> span:{} {}", parentApplication, span.getAgentId(), spanApplication, span.getAgentId());
                }
                addLinkData(inLinkDataMap, span, parentApplication, spanApplication);
            }

            addDot(span, spanApplication);

            if (serverMapDataFilter != null && serverMapDataFilter.filter(spanApplication)) {
                continue;
            }

            addNodeFromSpanEvent(span, spanApplication, transactionSpanMap);
        }
        return this;
    }

    private Application getSpanApplication(SpanBo span) {
        String applicationName = span.getApplicationName();
        int applicationServiceType = span.getApplicationServiceType();
        return this.applicationFactory.createApplication(getSpanService(span), applicationName, applicationServiceType);
    }

    private Service getSpanService(SpanBo span) {
        return new Service(span.getServiceName(), span.getServiceUid());
    }

    private void addLinkData(LinkDataMap linkDataMap, SpanBo span, Application parentApplication, Application spanApplication) {
        final short slotTime = getHistogramSlotTime(span, spanApplication.getServiceType());
        // might need to reconsider using collector's accept time for link statistics.
        // we need to convert to time window's timestamp. If not, it may lead to OOM due to mismatch in timeslots.
        long timestamp = timeWindow.refineTimestamp(span.getCollectorAcceptTime());

        final String spanAgentId = span.getAgentId();
        linkDataMap.addLinkData(parentApplication, spanAgentId, spanApplication, spanAgentId, timestamp, slotTime, 1);

        final HistogramSchema histogramSchema = spanApplication.getServiceType().getHistogramSchema();
        final short sumElapsedSlotTime = histogramSchema.getSumStatSlot().getSlotTime();
        final short maxElapsedSlotTime = histogramSchema.getMaxStatSlot().getSlotTime();
        final int elapsed = span.getElapsed();
        linkDataMap.addLinkData(parentApplication, spanAgentId, spanApplication, spanAgentId, timestamp, maxElapsedSlotTime, elapsed);
        linkDataMap.addLinkData(parentApplication, spanAgentId, spanApplication, spanAgentId, timestamp, sumElapsedSlotTime, elapsed);
    }

    private void addDot(SpanBo span, Application srcApplication) {
        final Dot dot = this.dotExtractor.newDot(span);
        this.dotExtractor.addDot(srcApplication, dot);
    }

    private MultiValueMap<Long, SpanBo> createTransactionSpanMap(List<SpanBo> transaction) {
        final MultiValueMap<Long, SpanBo> transactionSpanMap = new LinkedMultiValueMap<>(transaction.size());
        for (SpanBo span : transaction) {
            if (span.getTraceSourceType() == TraceSourceType.OPENTELEMETRY) {
                if (isParentSpanId(span.getSpanId(), transaction)) {
                    transactionSpanMap.add(span.getSpanId(), span);
                }

                createOpenTelemetryTransactionSpanMap(transaction, transactionSpanMap, span, span.getSpanEventBoList());
                for (SpanChunkBo spanChunkBo : span.getSpanChunkBoList()) {
                    createOpenTelemetryTransactionSpanMap(transaction, transactionSpanMap, span, spanChunkBo.getSpanEventBoList());
                }
            } else {
                if (transactionSpanMap.containsKey(span.getSpanId())) {
                    logger.warn("duplicated span found:{}", span);
                }
                transactionSpanMap.add(span.getSpanId(), span);
            }
        }
        return transactionSpanMap;
    }

    private void createOpenTelemetryTransactionSpanMap(List<SpanBo> transaction, MultiValueMap<Long, SpanBo> transactionSpanMap, SpanBo span, List<SpanEventBo> spanEventBoList) {
        for (SpanEventBo spanEventBo : spanEventBoList) {
            long spanId = OpenTelemetryAnnotationValueUtils.getSpanId(spanEventBo.getAnnotationBoList());
            if (spanId != OpenTelemetryAnnotationValueUtils.DEFAULT_SPAN_ID) {
                if (isParentSpanId(spanId, transaction)) {
                    transactionSpanMap.add(spanId, span);
                }
            }
        }
    }


    boolean isParentSpanId(long parentSpanId, List<SpanBo> transaction) {
        for (SpanBo span : transaction) {
            if (span.getParentSpanId() == parentSpanId) {
                return true;
            }
        }
        return false;
    }

    private Application createParentApplication(SpanBo span, MultiValueMap<Long, SpanBo> transactionSpanMap) {
        final SpanBo parentSpan = getParentsSpan(span, transactionSpanMap);
        final Service spanService = getSpanService(span);

        if (span.isRoot() || parentSpan == null) {
            ServiceType spanServiceType = this.registry.findServiceType(span.getServiceType());
            if (spanServiceType.isQueue()) {
                String applicationName = span.getAcceptorHost();
                if (applicationName == null) {
                    applicationName = span.getRemoteAddr();
                }
                if (applicationName == null) {
                    applicationName = span.getApplicationName();
                }
                return this.applicationFactory.createApplication(spanService, applicationName, spanServiceType);
            } else {
                String applicationName = newUserNodeName(span);
                return this.applicationFactory.createApplication(spanService, applicationName, ServiceType.USER.getCode());
            }
        } else {
            // create virtual queue node if current' span's service type is a queue AND :
            // 1. parent node's application service type is not a queue (it may have come from a queue that is traced)
            // 2. current node's application service type is not a queue (current node may be a queue that is traced)
            ServiceType spanServiceType = this.registry.findServiceType(span.getServiceType());
            if (spanServiceType.isQueue()) {
                ServiceType parentApplicationServiceType = this.registry.findServiceType(parentSpan.getApplicationServiceType());
                ServiceType spanApplicationServiceType = this.registry.findServiceType(span.getApplicationServiceType());
                if (!parentApplicationServiceType.isQueue() && !spanApplicationServiceType.isQueue()) {
                    String parentApplicationName = span.getAcceptorHost();
                    if (parentApplicationName == null) {
                        parentApplicationName = span.getRemoteAddr();
                    }
                    int parentServiceType = span.getServiceType();
                    return this.applicationFactory.createApplication(spanService, parentApplicationName, parentServiceType);
                }
            }
            String parentApplicationName = parentSpan.getApplicationName();
            int parentServiceType = parentSpan.getApplicationServiceType();
            return this.applicationFactory.createApplication(getSpanService(parentSpan), parentApplicationName, parentServiceType);
        }
    }

    private String newUserNodeName(SpanBo span) {
        String applicationName = span.getApplicationName();
        ServiceType applicationServiceType = this.registry.findServiceType(span.getApplicationServiceType());
        return UserNodeUtils.newUserNodeName(applicationName, applicationServiceType);
    }

    private SpanBo getParentsSpan(SpanBo currentSpan, MultiValueMap<Long, SpanBo> transactionSpanMap) {
        List<SpanBo> parentSpanCandidateList = transactionSpanMap.get(currentSpan.getParentSpanId());
        if (parentSpanCandidateList == null) {
            return null;
        }

        if (CollectionUtils.nullSafeSize(parentSpanCandidateList) == 1) {
            return parentSpanCandidateList.get(0);
        } else {
            for (SpanBo parentSpanCandidate : parentSpanCandidateList) {
                SpanAcceptor acceptor = new SpanReader(Collections.singletonList(parentSpanCandidate));
                boolean accept = acceptor.accept(new SpanVisitor() {
                    @Override
                    public boolean visit(BasicSpan basicSpan, SpanEventBo spanEventBo) {
                        if (spanEventBo.getNextSpanId() == currentSpan.getSpanId()) {
                            return SpanVisitor.ACCEPT;
                        }
                        return SpanVisitor.REJECT;
                    }
                });

                if (accept) {
                    return parentSpanCandidate;
                }
            }

            logger.warn("Can not find suitable ParentSpan.(CurrentSpan:{})", currentSpan);
            return parentSpanCandidateList.get(0);
        }
    }

    private void addNodeFromSpanEvent(SpanBo span, Application srcApplication, MultiValueMap<Long, SpanBo> transactionSpanMap) {
        /*
         * add span event statistics
         */
        final Map<Integer, LlmCallHosts> asyncLlmCalls = findAsyncLlmCalls(span);

        SpanAcceptor acceptor = new SpanReader(Collections.singletonList(span));
        acceptor.accept(new SpanVisitor() {
            private final LlmCallScope llmCallScope = new LlmCallScope();
            private BasicSpan basicSpan;

            @Override
            public boolean visit(BasicSpan basicSpan, SpanEventBo spanEventBo) {
                if (this.basicSpan != basicSpan) {
                    this.basicSpan = basicSpan;
                    llmCallScope.start(asyncLlmCalls.get(asyncIdOf(basicSpan)));
                }
                // the event of an asynchronous call is in a span chunk, and starts relative to the chunk's key time
                final long baseTime = basicSpan instanceof SpanChunkBo spanChunkBo ? spanChunkBo.getKeyTimeMillis() : span.getStartTimeMillis();
                final ServiceType eventServiceType = registry.findServiceType(spanEventBo.getServiceType());
                final LlmCallHosts enclosingLlmCallHosts = llmCallScope.visit(spanEventBo, eventServiceType.isLlm());
                if (eventServiceType.isLlm()) {
                    addLlmNode(span, baseTime, srcApplication, outLinkDataMap, spanEventBo, eventServiceType);
                } else {
                    addNode(span, baseTime, transactionSpanMap, srcApplication, outLinkDataMap, spanEventBo, eventServiceType,
                            enclosingLlmCallHosts);
                }
                return SpanVisitor.REJECT;
            }
        });
    }

    /**
     * The LLM calls that span chunks of the span are under, by the async id of the chunks: the chunk of an
     * asynchronous call made under an LLM event, such as the HTTP request that an LLM SDK sends from a thread of its
     * own, and the chunks of the asynchronous calls made in such a chunk (the HTTP client's own dispatch).
     */
    private Map<Integer, LlmCallHosts> findAsyncLlmCalls(SpanBo span) {
        final List<SpanChunkBo> spanChunks = span.getSpanChunkBoList();
        if (CollectionUtils.isEmpty(spanChunks)) {
            return Collections.emptyMap();
        }
        final Map<Integer, LlmCallHosts> asyncLlmCalls = new HashMap<>();
        final LlmCallScope llmCallScope = new LlmCallScope();
        llmCallScope.start(null);
        collectAsyncLlmCalls(span.getSpanEventBoList(), llmCallScope, asyncLlmCalls);
        // the agent takes an async id when the context of the call is recorded, so the chunk of a call comes after
        // the chunk that made the call
        final List<SpanChunkBo> chunksByAsyncId = new ArrayList<>(spanChunks);
        chunksByAsyncId.sort(Comparator.comparingInt(FilteredMapBuilder::asyncIdOf));
        for (SpanChunkBo spanChunk : chunksByAsyncId) {
            llmCallScope.start(asyncLlmCalls.get(asyncIdOf(spanChunk)));
            collectAsyncLlmCalls(spanChunk.getSpanEventBoList(), llmCallScope, asyncLlmCalls);
        }
        return asyncLlmCalls;
    }

    private void collectAsyncLlmCalls(List<SpanEventBo> spanEvents, LlmCallScope llmCallScope, Map<Integer, LlmCallHosts> asyncLlmCalls) {
        if (CollectionUtils.isEmpty(spanEvents)) {
            return;
        }
        for (SpanEventBo spanEvent : spanEvents) {
            final ServiceType eventServiceType = registry.findServiceType(spanEvent.getServiceType());
            llmCallScope.visit(spanEvent, eventServiceType.isLlm());
            final LlmCallHosts hosts = llmCallScope.current();
            if (hosts != null && spanEvent.getNextAsyncId() != NO_ASYNC_ID) {
                asyncLlmCalls.putIfAbsent(spanEvent.getNextAsyncId(), hosts);
            }
        }
    }

    private static int asyncIdOf(BasicSpan basicSpan) {
        if (basicSpan instanceof SpanChunkBo spanChunk) {
            final LocalAsyncIdBo localAsyncId = spanChunk.getLocalAsyncId();
            if (localAsyncId != null) {
                return localAsyncId.getAsyncId();
            }
        }
        return NO_ASYNC_ID;
    }

    /**
     * The LLM call that the span events of a span or of a span chunk are under. The events come in the order of their
     * sequence, so an event is under the LLM event before it while its depth is greater than the depth of that event.
     * The events of a span chunk that an LLM call made are all under that call.
     */
    private static final class LlmCallScope {
        private int depth;
        // null when the events are under no LLM call
        private LlmCallHosts hosts;

        /**
         * Starts the events of a span or of a span chunk.
         *
         * @param chunkLlmCallHosts the hosts of the LLM call that the span chunk is under, or null
         */
        void start(LlmCallHosts chunkLlmCallHosts) {
            this.hosts = chunkLlmCallHosts;
            this.depth = Integer.MIN_VALUE;
        }

        /**
         * @return the hosts of the LLM call that the event is under, or null when it is under none
         */
        LlmCallHosts visit(SpanEventBo spanEvent, boolean llmEvent) {
            if (this.hosts != null && spanEvent.getDepth() <= this.depth) {
                this.hosts = null;
            }
            final LlmCallHosts enclosing = this.hosts;
            if (llmEvent) {
                if (this.hosts == null) {
                    this.hosts = new LlmCallHosts();
                    this.depth = spanEvent.getDepth();
                }
                // an LLM call under another one (a chat span under an agent span) adds its own hosts
                this.hosts.add(spanEvent.getDestinationId());
                this.hosts.add(spanEvent.getEndPoint());
            }
            return enclosing;
        }

        /**
         * @return the hosts of the LLM call that the last event is under or is, or null
         */
        LlmCallHosts current() {
            return hosts;
        }
    }

    /**
     * An LLM call is added once, on the span event that completes it, with the elapsed time and the status of the call,
     * as the collector records its link ({@link LlmCallCompletion}). The completion event of a stream or of an
     * asynchronous call is in a span chunk, unless the call ended on the caller's own thread.
     */
    private void addLlmNode(SpanBo span, long baseTime, Application srcApplication, LinkDataMap outLinkDataMap,
                            SpanEventBo spanEvent, ServiceType eventServiceType) {
        final LlmCallCompletion call = LlmCallCompletion.read(spanEvent);
        if (call == null) {
            // the request event of a call that ends on a later event
            return;
        }
        final ServiceType destServiceType = LlmCallCompletion.nodeServiceType(eventServiceType, registry);
        final String dest = Objects.toString(spanEvent.getDestinationId(), LlmCallCompletion.UNKNOWN_DESTINATION);
        final Application destApplication = this.applicationFactory.createApplication(srcApplication.getService(), dest, destServiceType);

        final int elapsed = (int) Math.min(call.elapsed(), Integer.MAX_VALUE);
        final short slotTime = getHistogramSlotTime(call.isError(), elapsed, destServiceType);
        final long spanEventTimeStamp = timeWindow.refineTimestamp(baseTime + spanEvent.getStartElapsed());
        // endPoint may be null
        final String destinationAgentId = Objects.toString(spanEvent.getEndPoint(), destApplication.getApplicationName());
        outLinkDataMap.addLinkData(srcApplication, span.getAgentId(), destApplication, destinationAgentId, spanEventTimeStamp, slotTime, 1);
    }

    /**
     * @param baseTime              the start time of the span or the span chunk that the span event is in
     * @param enclosingLlmCallHosts the hosts of the LLM call that the span event is under, or null when it is under none
     */
    private void addNode(SpanBo span, long baseTime, MultiValueMap<Long, SpanBo> transactionSpanMap, Application srcApplication, LinkDataMap outLinkDataMap, SpanEventBo spanEvent, ServiceType eventServiceType,
                         LlmCallHosts enclosingLlmCallHosts) {
        ServiceType destServiceType = eventServiceType;
        final Service service = srcApplication.getService();

        if (destServiceType.isAlias()) {
            final Application destApplication = this.applicationFactory.createApplication(service, spanEvent.getDestinationId(), destServiceType);
            applicationHashMap.putIfAbsent(spanEvent.getEndPoint(), destApplication);
        }

        if (!destServiceType.isRecordStatistics()) {
            // internal method
            return;
        }

        String dest = Objects.toString(spanEvent.getDestinationId(), "Unknown");

        // convert to Unknown if destServiceType is a rpc client and there is no acceptor.
        // acceptor exists if there is a span with spanId identical to the current spanEvent's next spanId.
        // logic for checking acceptor
        if (destServiceType.isRpcClient()) {
            if (!transactionSpanMap.containsKey(spanEvent.getNextSpanId())) {

                Application replacedApplication = applicationHashMap.get(spanEvent.getDestinationId());
                if (replacedApplication == null) {
                    if (enclosingLlmCallHosts != null && enclosingLlmCallHosts.contains(spanEvent.getDestinationId())) {
                        // the HTTP request of the LLM call that the event is under, which its LLM node already draws
                        return;
                    }
                    destServiceType = ServiceType.UNKNOWN;
                } else {
                    //replace with alias instead of Unkown when exists
                    logger.debug("replace with alias {}", replacedApplication.getServiceType());
                    destServiceType = replacedApplication.getServiceType();
                    dest = replacedApplication.getApplicationName();
                }
            }
        }


        final Application destApplication = this.applicationFactory.createApplication(service, dest, destServiceType);

        final short slotTime = getHistogramSlotTime(spanEvent, destServiceType);

        // FIXME
        final long spanEventTimeStamp = timeWindow.refineTimestamp(baseTime + spanEvent.getStartElapsed());
        if (logger.isTraceEnabled()) {
            logger.trace("spanEvent  src:{} {} -> dest:{} {}", srcApplication, span.getAgentId(), destApplication, spanEvent.getEndPoint());
        }
        // endPoint may be null
        final String destinationAgentId = Objects.toString(spanEvent.getEndPoint(), destApplication.getApplicationName());
        outLinkDataMap.addLinkData(srcApplication, span.getAgentId(), destApplication, destinationAgentId, spanEventTimeStamp, slotTime, 1);
    }

    public FilteredMap build() {
        ResponseHistograms responseHistograms = responseHistogramsBuilder.build();
        LinkDataDuplexMap linkDataDuplexMap = new LinkDataDuplexMap(outLinkDataMap, inLinkDataMap);
        return new FilteredMap(linkDataDuplexMap, responseHistograms, dotExtractor);
    }

    private short getHistogramSlotTime(SpanEventBo spanEvent, ServiceType serviceType) {
        return getHistogramSlotTime(spanEvent.hasException(), spanEvent.getEndElapsed(), serviceType);
    }

    private short getHistogramSlotTime(SpanBo span, ServiceType serviceType) {
        boolean allException = span.hasError();
        return getHistogramSlotTime(allException, span.getElapsed(), serviceType);
    }

    private short getHistogramSlotTime(boolean hasException, int elapsedTime, ServiceType serviceType) {
        final HistogramSchema schema = serviceType.getHistogramSchema();
        final HistogramSlot histogramSlot = schema.findHistogramSlot(elapsedTime, hasException);
        return histogramSlot.getSlotTime();
    }
}
