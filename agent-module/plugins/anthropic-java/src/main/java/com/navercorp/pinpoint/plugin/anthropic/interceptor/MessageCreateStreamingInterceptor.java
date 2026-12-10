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

package com.navercorp.pinpoint.plugin.anthropic.interceptor;

import com.anthropic.core.http.HttpResponseFor;
import com.navercorp.pinpoint.bootstrap.context.AsyncContext;
import com.navercorp.pinpoint.bootstrap.context.MethodDescriptor;
import com.navercorp.pinpoint.bootstrap.context.SpanEventRecorder;
import com.navercorp.pinpoint.bootstrap.context.Trace;
import com.navercorp.pinpoint.bootstrap.context.TraceContext;
import com.navercorp.pinpoint.bootstrap.interceptor.SpanEventSimpleAroundInterceptorForPlugin;
import com.navercorp.pinpoint.bootstrap.util.ScopeUtils;
import com.navercorp.pinpoint.plugin.anthropic.AnthropicCompletionMethodDescriptor;
import com.navercorp.pinpoint.plugin.anthropic.AnthropicConstants;
import com.navercorp.pinpoint.plugin.anthropic.AnthropicPluginConfig;
import com.navercorp.pinpoint.plugin.anthropic.AnthropicRecording;
import com.navercorp.pinpoint.plugin.anthropic.AnthropicStreamState;
import com.navercorp.pinpoint.plugin.anthropic.AnthropicStreamStateAccessor;

/**
 * MessageServiceImpl.createStreaming(MessageCreateParams, RequestOptions): StreamResponse, and the createStreaming of
 * its raw-response API, which returns {@code HttpResponseFor<StreamResponse>} (only the outermost of the two, by
 * {@link AnthropicConstants#STREAM_CALL_SCOPE}).
 * <p>
 * This span event covers sending the request and receiving the response headers. The rest of the
 * stream is recorded later as an ANTHROPIC_INTERNAL event under the AsyncContext created here.
 */
public class MessageCreateStreamingInterceptor extends SpanEventSimpleAroundInterceptorForPlugin {
    private final boolean markError;
    private final boolean streamEnable;

    public MessageCreateStreamingInterceptor(TraceContext traceContext, MethodDescriptor methodDescriptor) {
        super(traceContext, methodDescriptor);
        this.markError = AnthropicPluginConfig.isMarkError(traceContext.getProfilerConfig());
        this.streamEnable = AnthropicPluginConfig.isStreamEnable(traceContext.getProfilerConfig());
        traceContext.cacheApi(AnthropicCompletionMethodDescriptor.STREAM);
    }

    @Override
    protected void beforeTrace(Trace trace, SpanEventRecorder recorder, Object target, Object[] args) {
        // The HTTP client called inside must not add the endpoint to the server map again, the LLM event records it.
        ScopeUtils.entryClientDestinationScope(trace);
    }

    @Override
    protected void afterTrace(Trace trace, SpanEventRecorder recorder, Object target, Object[] args, Object result, Throwable throwable) {
        ScopeUtils.leaveClientDestinationScope(trace);
    }

    @Override
    protected void doInBeforeTrace(SpanEventRecorder recorder, Object target, Object[] args) {
        recorder.recordServiceType(AnthropicConstants.ANTHROPIC);
        AnthropicRecording.recordRequest(recorder, target, args, true);
        recorder.attachFrameObject(System.nanoTime());
    }

    @Override
    protected void doInAfterTrace(SpanEventRecorder recorder, Object target, Object[] args, Object result, Throwable throwable) {
        final Object startFrame = recorder.detachFrameObject();
        recorder.recordApi(methodDescriptor);
        if (throwable != null) {
            AnthropicRecording.recordCall(recorder, true, AnthropicConstants.STATUS_ERROR, throwable);
            recorder.recordException(markError, throwable);
            return;
        }
        final Object stream = streamEnable ? streamResponse(result) : null;
        // Not an accessor when the SDK's own OpenTelemetry tracing wraps the stream (3.x): the request event only.
        if (!(stream instanceof AnthropicStreamStateAccessor)) {
            // The stream is not observed: the call is recorded here, without its usage.
            AnthropicRecording.recordCall(recorder, true, null, null);
            return;
        }
        final long startNanos = (startFrame instanceof Long) ? (Long) startFrame : System.nanoTime();
        final AsyncContext asyncContext = recorder.recordNextAsyncContext();
        final AnthropicStreamState state = new AnthropicStreamState(asyncContext, startNanos, markError,
                AnthropicRecording.newCall(target, args, true));
        ((AnthropicStreamStateAccessor) stream)._$PINPOINT$_setAnthropicStreamState(state);
    }

    /**
     * The StreamResponse of the call: the result of createStreaming, or the parsed response of the raw-response API.
     * Parsing does what createStreaming does right after the raw call: the response memoizes the StreamResponse, and
     * the stream is not read until the caller reads it.
     *
     * @return null when the response cannot be parsed; the caller's own parse() then throws
     */
    private static Object streamResponse(Object result) {
        if (!(result instanceof HttpResponseFor)) {
            return result;
        }
        try {
            return ((HttpResponseFor<?>) result).parse();
        } catch (Throwable th) {
            return null;
        }
    }
}
