/*
 * Copyright 2020 NAVER Corp.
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

package com.navercorp.pinpoint.web.filter.transaction;

import com.navercorp.pinpoint.common.server.bo.BasicSpan;
import com.navercorp.pinpoint.common.server.bo.SpanBo;
import com.navercorp.pinpoint.common.server.bo.SpanEventBo;
import com.navercorp.pinpoint.common.server.trace.LlmCallCompletion;
import com.navercorp.pinpoint.common.trace.ServiceType;
import com.navercorp.pinpoint.loader.service.ServiceTypeRegistryService;
import com.navercorp.pinpoint.web.filter.Filter;
import com.navercorp.pinpoint.web.filter.responsetime.SpanEventResponseConditionFilter;
import com.navercorp.pinpoint.web.filter.visitor.SpanAcceptor;
import com.navercorp.pinpoint.web.filter.visitor.SpanReader;
import com.navercorp.pinpoint.web.filter.visitor.SpanVisitor;

import java.util.List;
import java.util.Objects;

/**
 * WAS -> BACKEND (non-WAS)
 */
public class WasToBackendFilter implements Filter<LinkContext> {
    private final SpanEventResponseConditionFilter spanEventResponseConditionFilter;
    private final ServiceTypeRegistryService registry;

    public WasToBackendFilter(SpanEventResponseConditionFilter spanEventResponseConditionFilter, ServiceTypeRegistryService registry) {
        this.spanEventResponseConditionFilter = Objects.requireNonNull(spanEventResponseConditionFilter, "spanEventResponseConditionFilter");
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    public boolean include(LinkContext linkContext) {
        final List<SpanBo> fromNode = linkContext.findFromNode();
        SpanAcceptor acceptor = new SpanReader(fromNode);
        return acceptor.accept(new SpanVisitor() {
            @Override
            public boolean visit(BasicSpan basicSpan, SpanEventBo spanEventBo) {
                return filter(basicSpan, spanEventBo, linkContext);
            }
        });
    }

    private boolean filter(BasicSpan basicSpan, SpanEventBo event, LinkContext linkContext) {
        final ServiceType eventServiceType = linkContext.findServiceType(event.getServiceType());
        if (eventServiceType.isLlm()) {
            return filterLlm(event, eventServiceType, linkContext);
        }
        if (linkContext.isToApplicationName(event.getDestinationId(), eventServiceType)) {
            if (spanEventResponseConditionFilter.include(event)) {
                return SpanVisitor.ACCEPT;
            }
        }
        return SpanVisitor.REJECT;
    }

    /**
     * An LLM call matches on the span event that completes it, with its node, elapsed time and status, as the server
     * map records the call's link ({@link LlmCallCompletion}).
     */
    private boolean filterLlm(SpanEventBo event, ServiceType eventServiceType, LinkContext linkContext) {
        final LlmCallCompletion call = LlmCallCompletion.read(event);
        if (call == null) {
            // not a completion: the request event of a call that ends on a later event, or the HTTP send of an
            // async call
            return SpanVisitor.REJECT;
        }
        final ServiceType nodeServiceType = LlmCallCompletion.nodeServiceType(eventServiceType, registry);
        final String nodeName = Objects.toString(event.getDestinationId(), LlmCallCompletion.UNKNOWN_DESTINATION);
        if (linkContext.isToApplicationName(nodeName, nodeServiceType)) {
            if (spanEventResponseConditionFilter.include(call.elapsed(), call.isError())) {
                return SpanVisitor.ACCEPT;
            }
        }
        return SpanVisitor.REJECT;
    }

}
