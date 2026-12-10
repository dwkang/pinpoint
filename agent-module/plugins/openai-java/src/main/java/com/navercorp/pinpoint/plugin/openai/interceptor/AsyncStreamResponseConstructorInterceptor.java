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

import com.navercorp.pinpoint.bootstrap.interceptor.AroundInterceptor;
import com.navercorp.pinpoint.bootstrap.interceptor.scope.InterceptorScope;
import com.navercorp.pinpoint.bootstrap.interceptor.scope.InterceptorScopeInvocation;
import com.navercorp.pinpoint.bootstrap.logging.PluginLogManager;
import com.navercorp.pinpoint.bootstrap.logging.PluginLogger;
import com.navercorp.pinpoint.plugin.openai.AsyncStreamFutureCallback;
import com.navercorp.pinpoint.plugin.openai.OpenAiConstants;
import com.navercorp.pinpoint.plugin.openai.OpenAiStreamState;
import com.navercorp.pinpoint.plugin.openai.StreamFutureGetter;
import com.navercorp.pinpoint.plugin.openai.StreamFutureSetter;

import java.util.concurrent.CompletableFuture;

/**
 * The constructor of {@code AsyncStreamResponseKt$toAsync$1}, the AsyncStreamResponse of an async createStreaming, only
 * inside that call ({@link OpenAiConstants#ASYNC_CALL_SCOPE}, whose attachment is the call's stream state).
 * <p>
 * Its captured future of the StreamResponse ({@code $this_toAsync}) is swapped for one that first attaches the stream
 * state to the StreamResponse ({@link AsyncStreamFutureCallback}). The SDK reads that field when the caller subscribes
 * or closes, after the constructor, so it reads a StreamResponse that carries the state, and the StreamResponseKt$map$1
 * hooks observe the stream as for the blocking client.
 */
public class AsyncStreamResponseConstructorInterceptor implements AroundInterceptor {
    private final PluginLogger logger = PluginLogManager.getLogger(getClass());
    private final InterceptorScope scope;

    public AsyncStreamResponseConstructorInterceptor(InterceptorScope scope) {
        this.scope = scope;
    }

    @Override
    public void before(Object target, Object[] args) {
    }

    @Override
    @SuppressWarnings({"rawtypes", "unchecked"})
    public void after(Object target, Object[] args, Object result, Throwable throwable) {
        if (throwable != null || scope == null || !(target instanceof StreamFutureGetter) || !(target instanceof StreamFutureSetter)) {
            return;
        }
        final InterceptorScopeInvocation invocation = scope.getCurrentInvocation();
        if (invocation == null || !(invocation.getAttachment() instanceof OpenAiStreamState)) {
            return;
        }
        final OpenAiStreamState state = (OpenAiStreamState) invocation.getAttachment();
        try {
            final CompletableFuture future = ((StreamFutureGetter) target)._$PINPOINT$_getOpenAiStreamFuture();
            if (future == null) {
                return;
            }
            ((StreamFutureSetter) target)._$PINPOINT$_setOpenAiStreamFuture(future.whenComplete(new AsyncStreamFutureCallback(state)));
            state.markAttached();
        } catch (Throwable th) {
            logger.warn("Failed to observe the OpenAI async stream. Caused:{}", th.getMessage(), th);
        }
    }
}
