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

public final class OpenAiRecording {
    private OpenAiRecording() {
    }

    public static void recordRequest(SpanEventRecorder recorder, Object target, Object[] args, boolean stream) {
        OpenAiAttributes.recordDestination(recorder, target);
        OpenAiAttributes.recordRequest(recorder, OpenAiAttributes.firstArg(args), stream);
    }

    public static void recordResponse(SpanEventRecorder recorder, Object result) {
        OpenAiAttributes.recordResponse(recorder, result);
    }

    public static OpenAiStreamState newStreamState(AsyncContext asyncContext, long startNanos, Object[] args, boolean markError) {
        final Object params = OpenAiAttributes.firstArg(args);
        return new OpenAiStreamState(asyncContext, startNanos,
                OpenAiAttributes.includeUsage(params), OpenAiAttributes.expectedChoices(params), markError);
    }
}
