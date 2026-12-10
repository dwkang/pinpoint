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
import com.navercorp.pinpoint.bootstrap.context.TraceContext;
import com.navercorp.pinpoint.bootstrap.interceptor.SpanEventSimpleAroundInterceptorForPlugin;
import com.navercorp.pinpoint.common.trace.AnnotationKey;
import com.navercorp.pinpoint.common.trace.AnnotationKeyProvider;
import com.navercorp.pinpoint.common.trace.ServiceType;
import com.navercorp.pinpoint.common.trace.ServiceTypeProvider;
import com.navercorp.pinpoint.plugin.spring.ai.SpringAiAttributes;

/**
 * {@code call(String, ToolContext)} of MethodToolCallback and FunctionToolCallback, to which {@code call(String)}
 * delegates: a tool that Spring AI runs for the model, between its model requests. The event records the tool's name;
 * its arguments and result are content of the conversation, which is not captured.
 */
public class ToolCallbackCallInterceptor extends SpanEventSimpleAroundInterceptorForPlugin {
    private static final ServiceType SPRING_AI_TOOL = ServiceTypeProvider.getByName("SPRING_AI_TOOL");
    private static final AnnotationKey TOOL_NAME = AnnotationKeyProvider.getByCode(432);

    private final boolean markError;

    public ToolCallbackCallInterceptor(TraceContext traceContext, MethodDescriptor methodDescriptor) {
        super(traceContext, methodDescriptor);
        this.markError = traceContext.getProfilerConfig().readBoolean("profiler.spring.ai.mark.error", true);
    }

    @Override
    protected void doInBeforeTrace(SpanEventRecorder recorder, Object target, Object[] args) {
        recorder.recordServiceType(SPRING_AI_TOOL);
        final String name = SpringAiAttributes.toolName(target);
        if (name != null) {
            recorder.recordAttribute(TOOL_NAME, name);
        }
    }

    @Override
    protected void doInAfterTrace(SpanEventRecorder recorder, Object target, Object[] args, Object result, Throwable throwable) {
        recorder.recordApi(methodDescriptor);
        recorder.recordException(markError, throwable);
    }
}
