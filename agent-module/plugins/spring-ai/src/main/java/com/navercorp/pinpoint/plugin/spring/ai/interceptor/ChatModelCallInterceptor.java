/*
 * Copyright 2026 NAVER Corp.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.navercorp.pinpoint.plugin.spring.ai.interceptor;

import com.navercorp.pinpoint.bootstrap.context.MethodDescriptor;
import com.navercorp.pinpoint.bootstrap.context.SpanEventRecorder;
import com.navercorp.pinpoint.bootstrap.context.Trace;
import com.navercorp.pinpoint.bootstrap.context.TraceContext;
import com.navercorp.pinpoint.bootstrap.interceptor.SpanEventSimpleAroundInterceptorForPlugin;
import com.navercorp.pinpoint.bootstrap.util.ScopeUtils;
import com.navercorp.pinpoint.common.trace.ServiceType;
import com.navercorp.pinpoint.plugin.spring.ai.SpringAiAttributes;
import com.navercorp.pinpoint.plugin.spring.ai.SpringAiChatModel;

/**
 * {@code internalCall(Prompt, ChatResponse): ChatResponse} of a Spring AI 2.x chat model, which sends one model request.
 * The call is recorded on this event, which completes it, as the SDK plugins record a synchronous call.
 */
public class ChatModelCallInterceptor extends SpanEventSimpleAroundInterceptorForPlugin {
    private final SpringAiChatModel model;
    private final ServiceType serviceType;
    private final boolean markError;

    public ChatModelCallInterceptor(TraceContext traceContext, MethodDescriptor methodDescriptor, String model) {
        super(traceContext, methodDescriptor);
        this.model = SpringAiChatModel.valueOf(model);
        this.serviceType = SpringAiAttributes.serviceType(this.model.serviceTypeName());
        this.markError = traceContext.getProfilerConfig().readBoolean("profiler.spring.ai.mark.error", true);
    }

    @Override
    protected void beforeTrace(Trace trace, SpanEventRecorder recorder, Object target, Object[] args) {
        // The SDK's HTTP client must not add the endpoint to the server map again, this event records it.
        ScopeUtils.entryClientDestinationScope(trace);
    }

    @Override
    protected void afterTrace(Trace trace, SpanEventRecorder recorder, Object target, Object[] args, Object result, Throwable throwable) {
        ScopeUtils.leaveClientDestinationScope(trace);
    }

    @Override
    protected void doInBeforeTrace(SpanEventRecorder recorder, Object target, Object[] args) {
        recorder.recordServiceType(serviceType);
        SpringAiAttributes.recordDestination(recorder, SpringAiAttributes.baseUri(target, model.clientField()));
        SpringAiAttributes.recordRequest(recorder, args != null && args.length > 0 ? args[0] : null);
    }

    @Override
    protected void doInAfterTrace(SpanEventRecorder recorder, Object target, Object[] args, Object result, Throwable throwable) {
        recorder.recordApi(methodDescriptor);
        if (throwable != null) {
            SpringAiAttributes.recordCall(recorder, model.provider(), SpringAiAttributes.STATUS_ERROR, throwable);
            recorder.recordException(markError, throwable);
            return;
        }
        SpringAiAttributes.recordCall(recorder, model.provider(), SpringAiAttributes.STATUS_COMPLETED, null);
        SpringAiAttributes.recordResponse(recorder, result, model.promptTokensWithoutCache());
    }
}
