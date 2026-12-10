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

package com.navercorp.pinpoint.plugin.openai.interceptor;

import com.navercorp.pinpoint.bootstrap.context.AsyncContext;
import com.navercorp.pinpoint.bootstrap.context.MethodDescriptor;
import com.navercorp.pinpoint.bootstrap.context.SpanEventRecorder;
import com.navercorp.pinpoint.bootstrap.context.TraceContext;
import com.navercorp.pinpoint.bootstrap.interceptor.SpanEventSimpleAroundInterceptorForPlugin;
import com.navercorp.pinpoint.bootstrap.interceptor.scope.InterceptorScope;
import com.navercorp.pinpoint.bootstrap.interceptor.scope.InterceptorScopeInvocation;
import com.navercorp.pinpoint.plugin.openai.OpenAiCompletionMethodDescriptor;
import com.navercorp.pinpoint.plugin.openai.OpenAiConstants;
import com.navercorp.pinpoint.plugin.openai.OpenAiPluginConfig;
import com.navercorp.pinpoint.plugin.openai.OpenAiRecording;
import com.navercorp.pinpoint.plugin.openai.OpenAiStreamState;

/**
 * ChatCompletionServiceAsyncImpl.createStreaming(ChatCompletionCreateParams, RequestOptions): AsyncStreamResponse
 * <p>
 * The SDK sends the request on another thread and reads the stream on its stream handler executor. The call's stream
 * state is the attachment of the {@link OpenAiConstants#ASYNC_CALL_SCOPE}: the AsyncStreamResponse built inside the call
 * attaches it to the StreamResponse it reads ({@link AsyncStreamResponseConstructorInterceptor}), and the RequestOptions
 * take its AsyncContext to the HTTP send ({@link RequestOptionsConstructorInterceptor}), as for an async create. The
 * rest of the stream is recorded later as an OPENAI_INTERNAL event under that AsyncContext.
 */
public class ChatCompletionCreateStreamingAsyncInterceptor extends SpanEventSimpleAroundInterceptorForPlugin {
    private final boolean markError;
    private final boolean streamEnable;
    private final InterceptorScope scope;

    public ChatCompletionCreateStreamingAsyncInterceptor(TraceContext traceContext, MethodDescriptor methodDescriptor, InterceptorScope scope) {
        super(traceContext, methodDescriptor);
        this.markError = OpenAiPluginConfig.isMarkError(traceContext.getProfilerConfig());
        this.streamEnable = OpenAiPluginConfig.isStreamEnable(traceContext.getProfilerConfig());
        this.scope = scope;
        traceContext.cacheApi(OpenAiCompletionMethodDescriptor.STREAM);
    }

    @Override
    protected void doInBeforeTrace(SpanEventRecorder recorder, Object target, Object[] args) {
        recorder.recordServiceType(OpenAiConstants.OPENAI);
        OpenAiRecording.recordRequest(recorder, target, args, true);
        final AsyncContext asyncContext = recorder.recordNextAsyncContext();
        final Object attachment = streamEnable
                ? OpenAiRecording.newStreamState(asyncContext, System.nanoTime(), args, markError, OpenAiRecording.newCall(target, args, true))
                : asyncContext;
        recorder.attachFrameObject(attachment);
        final InterceptorScopeInvocation invocation = currentInvocation();
        if (invocation != null) {
            invocation.setAttachment(attachment);
        }
    }

    @Override
    protected void doInAfterTrace(SpanEventRecorder recorder, Object target, Object[] args, Object result, Throwable throwable) {
        final Object frame = recorder.detachFrameObject();
        final InterceptorScopeInvocation invocation = currentInvocation();
        if (invocation != null) {
            invocation.removeAttachment();
        }
        recorder.recordApi(methodDescriptor);
        if (throwable != null) {
            OpenAiRecording.recordCall(recorder, true, OpenAiConstants.STATUS_ERROR, throwable);
            recorder.recordException(markError, throwable);
            return;
        }
        if (!(frame instanceof OpenAiStreamState) || !((OpenAiStreamState) frame).isAttached()) {
            // The stream is not observed: the call is recorded here, without its usage.
            OpenAiRecording.recordCall(recorder, true, null, null);
        }
    }

    private InterceptorScopeInvocation currentInvocation() {
        if (scope == null) {
            return null;
        }
        return scope.getCurrentInvocation();
    }
}
