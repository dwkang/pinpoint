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
import com.navercorp.pinpoint.bootstrap.context.Trace;
import com.navercorp.pinpoint.bootstrap.context.TraceBlock;
import com.navercorp.pinpoint.bootstrap.logging.PluginLogManager;
import com.navercorp.pinpoint.bootstrap.logging.PluginLogger;
import com.navercorp.pinpoint.bootstrap.util.ScopeUtils;

/**
 * Records one span event through an AsyncContext from plugin code that is not itself an
 * intercepted method (a stream event callback, a CompletableFuture callback).
 * <p>
 * The sequence mirrors {@code AsyncContextTraceBlockSimpleAroundInterceptor}:
 * <ul>
 *   <li>If the current thread already has the parent trace bound (the caller iterates the stream on
 *   its own request thread), {@code continueAsyncTraceObject} returns that trace, the event is
 *   nested in the parent's current call stack, and the parent is not closed because
 *   {@code ScopeUtils.isAsyncTraceEndScope} is false for a non-async trace.</li>
 *   <li>Otherwise a new async child trace is created, recorded and closed here.</li>
 * </ul>
 */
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
            record0(asyncContext, callback);
        } catch (Throwable th) {
            logger.warn("Failed to record Anthropic completion event. Caused:{}", th.getMessage(), th);
        }
    }

    private static void record0(AsyncContext asyncContext, Callback callback) {
        final Trace trace;
        try {
            trace = asyncContext.continueAsyncTraceObject(true);
        } catch (Throwable th) {
            logger.warn("Failed to continue async trace. Caused:{}", th.getMessage(), th);
            return;
        }
        if (trace == null) {
            return;
        }
        ScopeUtils.entryAsyncTraceScope(trace);
        final TraceBlock block = trace.getTraceBlock(asyncContext);
        try {
            block.begin();
            callback.record(block);
        } catch (Throwable th) {
            if (logger.isWarnEnabled()) {
                logger.warn("Failed to record Anthropic completion event. Caused:{}", th.getMessage(), th);
            }
        } finally {
            final boolean scopeLeft = ScopeUtils.leaveAsyncTraceScope(trace);
            try {
                block.close();
            } catch (Throwable th) {
                logger.debug("Failed to close trace block", th);
            }
            if (!scopeLeft || ScopeUtils.isAsyncTraceEndScope(trace)) {
                trace.close();
                asyncContext.close();
            }
        }
    }
}
