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

import com.navercorp.pinpoint.bootstrap.logging.PluginLogManager;
import com.navercorp.pinpoint.bootstrap.logging.PluginLogger;

import java.util.concurrent.CompletionException;
import java.util.function.BiConsumer;

/**
 * whenComplete action on the future of the StreamResponse that the AsyncStreamResponse of an async createStreaming
 * reads. It attaches the call's stream state to the StreamResponse, so reading and closing it complete the call as for
 * a stream of the blocking client. A request that failed (an HTTP error status) completes the call as failed. A class,
 * not a lambda, on purpose.
 */
public final class AsyncStreamFutureCallback implements BiConsumer<Object, Throwable> {
    private static final PluginLogger logger = PluginLogManager.getLogger(AsyncStreamFutureCallback.class);

    private final OpenAiStreamState state;

    public AsyncStreamFutureCallback(OpenAiStreamState state) {
        this.state = state;
    }

    /**
     * Never throws: an exception here would fail the future that the SDK reads the stream from.
     */
    @Override
    public void accept(Object streamResponse, Throwable throwable) {
        try {
            if (throwable != null) {
                state.onError(unwrap(throwable));
            } else if (streamResponse instanceof OpenAiStreamStateAccessor) {
                ((OpenAiStreamStateAccessor) streamResponse)._$PINPOINT$_setOpenAiStreamState(state);
            } else {
                state.onUnobserved();
            }
        } catch (Throwable th) {
            logger.warn("Failed to observe the OpenAI async stream. Caused:{}", th.getMessage(), th);
        }
    }

    private static Throwable unwrap(Throwable throwable) {
        if (throwable instanceof CompletionException && throwable.getCause() != null) {
            return throwable.getCause();
        }
        return throwable;
    }
}
