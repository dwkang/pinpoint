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

import com.navercorp.pinpoint.bootstrap.interceptor.AroundInterceptor;
import com.navercorp.pinpoint.bootstrap.logging.PluginLogManager;
import com.navercorp.pinpoint.bootstrap.logging.PluginLogger;
import com.navercorp.pinpoint.plugin.anthropic.AnthropicStreamState;
import com.navercorp.pinpoint.plugin.anthropic.EventObservingTransform;
import com.navercorp.pinpoint.plugin.anthropic.StreamTransformGetter;
import com.navercorp.pinpoint.plugin.anthropic.StreamTransformSetter;
import kotlin.jvm.functions.Function1;

/**
 * StreamResponseKt$map$1.stream(): before the wrapper reads {@code $transform}, swap it for an
 * event-observing transform. Only the wrapper that carries an AnthropicStreamState (the object returned
 * to the caller) is touched; inner wrappers in the same chain are left alone.
 */
public class StreamResponseStreamInterceptor implements AroundInterceptor {
    private final PluginLogger logger = PluginLogManager.getLogger(getClass());

    @Override
    @SuppressWarnings("rawtypes")
    public void before(Object target, Object[] args) {
        final AnthropicStreamState state = AnthropicStreamState.of(target);
        if (state == null || state.isCompleted()) {
            return;
        }
        if (!(target instanceof StreamTransformGetter) || !(target instanceof StreamTransformSetter)) {
            return;
        }
        try {
            final Function1 current = ((StreamTransformGetter) target)._$PINPOINT$_getAnthropicTransform();
            if (current == null || current instanceof EventObservingTransform) {
                return;
            }
            ((StreamTransformSetter) target)._$PINPOINT$_setAnthropicTransform(new EventObservingTransform(current, state));
        } catch (Throwable th) {
            logger.warn("Failed to install stream event observer. Caused:{}", th.getMessage(), th);
        }
    }

    @Override
    public void after(Object target, Object[] args, Object result, Throwable throwable) {
    }
}
