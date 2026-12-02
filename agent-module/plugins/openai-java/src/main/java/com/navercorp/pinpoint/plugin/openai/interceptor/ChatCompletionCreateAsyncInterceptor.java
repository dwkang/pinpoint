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
import com.navercorp.pinpoint.plugin.openai.AsyncChatCompletionCallback;
import com.navercorp.pinpoint.plugin.openai.OpenAiCall;
import com.navercorp.pinpoint.plugin.openai.OpenAiCompletionMethodDescriptor;
import com.navercorp.pinpoint.plugin.openai.OpenAiConstants;
import com.navercorp.pinpoint.plugin.openai.OpenAiPluginConfig;
import com.navercorp.pinpoint.plugin.openai.OpenAiRecording;

import java.util.concurrent.CompletableFuture;

/**
 * ChatCompletionServiceAsyncImpl.create(ChatCompletionCreateParams, RequestOptions): CompletableFuture
 * <p>
 * The returned future cannot be replaced, so a whenComplete callback is registered on it. The
 * future returned by whenComplete is intentionally ignored; the caller's future is unchanged.
 */
public class ChatCompletionCreateAsyncInterceptor extends SpanEventSimpleAroundInterceptorForPlugin {
    private final boolean markError;

    public ChatCompletionCreateAsyncInterceptor(TraceContext traceContext, MethodDescriptor methodDescriptor) {
        super(traceContext, methodDescriptor);
        this.markError = OpenAiPluginConfig.isMarkError(traceContext.getProfilerConfig());
        traceContext.cacheApi(OpenAiCompletionMethodDescriptor.ASYNC);
    }

    @Override
    protected void doInBeforeTrace(SpanEventRecorder recorder, Object target, Object[] args) {
        recorder.recordServiceType(OpenAiConstants.OPENAI);
        OpenAiRecording.recordRequest(recorder, target, args, false);
        recorder.attachFrameObject(System.nanoTime());
    }

    @Override
    @SuppressWarnings("unchecked")
    protected void doInAfterTrace(SpanEventRecorder recorder, Object target, Object[] args, Object result, Throwable throwable) {
        final Object startFrame = recorder.detachFrameObject();
        recorder.recordApi(methodDescriptor);
        if (throwable != null) {
            OpenAiRecording.recordCall(recorder, false, OpenAiConstants.STATUS_ERROR, throwable);
            recorder.recordException(markError, throwable);
            return;
        }
        if (!(result instanceof CompletableFuture)) {
            // The end of the call is not observed: it is recorded here, without its response.
            OpenAiRecording.recordCall(recorder, false, null, null);
            return;
        }
        final long startNanos = (startFrame instanceof Long) ? (Long) startFrame : System.nanoTime();
        final AsyncContext asyncContext = recorder.recordNextAsyncContext();
        final OpenAiCall call = OpenAiRecording.newCall(target, args, false);
        ((CompletableFuture<Object>) result).whenComplete(new AsyncChatCompletionCallback(asyncContext, startNanos, markError, call));
    }
}
