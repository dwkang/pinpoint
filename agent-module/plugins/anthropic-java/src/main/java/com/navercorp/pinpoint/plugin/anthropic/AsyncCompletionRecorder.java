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

package com.navercorp.pinpoint.plugin.anthropic;

import com.navercorp.pinpoint.bootstrap.context.AsyncContext;
import com.navercorp.pinpoint.bootstrap.context.SpanEventRecorder;
import com.navercorp.pinpoint.bootstrap.logging.PluginLogManager;
import com.navercorp.pinpoint.bootstrap.logging.PluginLogger;

/** Records a stream or future completion under the request that started the call. */
public final class AsyncCompletionRecorder {
    private static final PluginLogger logger = PluginLogManager.getLogger(AsyncCompletionRecorder.class);

    public interface Callback {
        void record(SpanEventRecorder recorder);
    }

    private AsyncCompletionRecorder() {
    }

    /**
     * Never throws: it runs inside the SDK's stream pipeline and future callbacks, where an exception of the agent
     * would reach the application in place of the SDK's own.
     */
    public static void record(AsyncContext asyncContext, Callback callback) {
        if (asyncContext == null) {
            return;
        }
        try {
            asyncContext.recordSpanEvent(callback::record);
        } catch (Throwable th) {
            logger.warn("Failed to record Anthropic completion event. Caused:{}", th.getMessage(), th);
        }
    }
}
