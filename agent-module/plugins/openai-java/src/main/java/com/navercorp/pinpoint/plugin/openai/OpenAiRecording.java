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

package com.navercorp.pinpoint.plugin.openai;

import com.navercorp.pinpoint.bootstrap.context.AsyncContext;
import com.navercorp.pinpoint.bootstrap.context.SpanEventRecorder;

/**
 * What the interceptors record. A call is recorded on the span event that completes it, which carries
 * gen_ai.provider.name: the request event of a synchronous call, of a call that throws or of a stream that is not
 * observed, else the OPENAI_INTERNAL event recorded when the stream or the async future ends.
 */
public final class OpenAiRecording {
    private OpenAiRecording() {
    }

    public static void recordRequest(SpanEventRecorder recorder, Object target, Object[] args, boolean stream) {
        OpenAiAttributes.recordDestination(recorder, OpenAiAttributes.baseUri(target));
        OpenAiAttributes.recordRequest(recorder, OpenAiAttributes.firstArg(args), stream);
    }

    public static void recordResponse(SpanEventRecorder recorder, Object result) {
        OpenAiAttributes.recordResponse(recorder, result);
    }

    /**
     * Records the call on its request event, when that event completes it. The request model is already there.
     *
     * @param status {@link OpenAiConstants#STATUS_COMPLETED} or {@link OpenAiConstants#STATUS_ERROR}; null when the
     *               end of the call is not observed (a stream that is not tracked)
     * @param error  the exception that failed the call, or null
     */
    public static void recordCall(SpanEventRecorder recorder, boolean stream, String status, Throwable error) {
        OpenAiAttributes.recordCall(recorder, null, stream, status, error);
    }

    /**
     * The request half of a call that the completion event records: see {@link OpenAiCall}.
     */
    public static OpenAiCall newCall(Object target, Object[] args, boolean stream) {
        return new OpenAiCall(OpenAiAttributes.requestModel(OpenAiAttributes.firstArg(args)),
                OpenAiAttributes.baseUri(target), stream);
    }

    public static OpenAiStreamState newStreamState(AsyncContext asyncContext, long startNanos, Object[] args, boolean markError,
                                                   OpenAiCall call) {
        final Object params = OpenAiAttributes.firstArg(args);
        return new OpenAiStreamState(asyncContext, startNanos,
                OpenAiAttributes.includeUsage(params), OpenAiAttributes.expectedChoices(params), markError, call);
    }
}
