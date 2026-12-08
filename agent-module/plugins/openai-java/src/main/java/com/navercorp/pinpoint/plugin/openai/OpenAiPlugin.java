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

import com.navercorp.pinpoint.bootstrap.instrument.InstrumentClass;
import com.navercorp.pinpoint.bootstrap.instrument.InstrumentException;
import com.navercorp.pinpoint.bootstrap.instrument.InstrumentMethod;
import com.navercorp.pinpoint.bootstrap.instrument.Instrumentor;
import com.navercorp.pinpoint.bootstrap.instrument.transformer.MatchableTransformTemplate;
import com.navercorp.pinpoint.bootstrap.instrument.transformer.MatchableTransformTemplateAware;
import com.navercorp.pinpoint.bootstrap.instrument.transformer.TransformCallback;
import com.navercorp.pinpoint.bootstrap.logging.PluginLogManager;
import com.navercorp.pinpoint.bootstrap.logging.PluginLogger;
import com.navercorp.pinpoint.bootstrap.plugin.ProfilerPlugin;
import com.navercorp.pinpoint.bootstrap.plugin.ProfilerPluginSetupContext;
import com.navercorp.pinpoint.plugin.openai.interceptor.ChatCompletionCreateAsyncInterceptor;
import com.navercorp.pinpoint.plugin.openai.interceptor.ChatCompletionCreateInterceptor;
import com.navercorp.pinpoint.plugin.openai.interceptor.ChatCompletionCreateStreamingInterceptor;
import com.navercorp.pinpoint.plugin.openai.interceptor.StreamResponseCloseInterceptor;
import com.navercorp.pinpoint.plugin.openai.interceptor.StreamResponseStreamInterceptor;

import java.security.ProtectionDomain;

/**
 * Pinpoint plugin for openai-java 3.x / 4.x Chat Completions.
 * <p>
 * Pinpoint interceptors cannot replace return values, so instead of wrapping the SDK's responses:
 * <ul>
 *   <li>sync: the top-level {@code ChatCompletionServiceImpl.create} is intercepted, which already
 *   returns the parsed ChatCompletion (the raw-response API used directly is not covered);</li>
 *   <li>async: a {@code whenComplete} callback is attached to the returned future;</li>
 *   <li>streaming: state is stored on the returned StreamResponse wrapper, and when {@code stream()} is called its
 *   captured {@code $transform} is swapped for a chunk-observing one, and the stream it maps ({@code $this_map})
 *   for one that observes what the SDK throws while it reads the stream.</li>
 * </ul>
 */
public class OpenAiPlugin implements ProfilerPlugin, MatchableTransformTemplateAware {
    static final String CHAT_COMPLETION_SERVICE = "com.openai.services.blocking.chat.ChatCompletionServiceImpl";
    static final String CHAT_COMPLETION_SERVICE_ASYNC = "com.openai.services.async.chat.ChatCompletionServiceAsyncImpl";
    /** Anonymous object created by the internal extension {@code StreamResponse<T>.map(transform)} in StreamResponse.kt. */
    static final String STREAM_RESPONSE_MAP = "com.openai.core.http.StreamResponseKt$map$1";
    static final String STREAM_TRANSFORM_FIELD = "$transform";
    /** The stream the wrapper maps: the receiver of the extension, which Kotlin captures as {@code $this_map}. */
    static final String STREAM_SOURCE_FIELD = "$this_map";

    static final String CREATE_PARAMS = "com.openai.models.chat.completions.ChatCompletionCreateParams";
    static final String REQUEST_OPTIONS = "com.openai.core.RequestOptions";

    private final PluginLogger logger = PluginLogManager.getLogger(this.getClass());
    private MatchableTransformTemplate transformTemplate;

    @Override
    public void setup(ProfilerPluginSetupContext context) {
        final OpenAiPluginConfig config = new OpenAiPluginConfig(context.getConfig());
        if (!config.isEnable()) {
            logger.info("Disable {}", this.getClass().getSimpleName());
            return;
        }
        logger.info("{} config:{}", this.getClass().getSimpleName(), config);

        transformTemplate.transform(CHAT_COMPLETION_SERVICE, ChatCompletionServiceTransform.class);
        if (config.isAsyncEnable()) {
            transformTemplate.transform(CHAT_COMPLETION_SERVICE_ASYNC, ChatCompletionServiceAsyncTransform.class);
        }
        if (config.isStreamEnable()) {
            transformTemplate.transform(STREAM_RESPONSE_MAP, StreamResponseMapTransform.class);
        }
    }

    static void addClientOptionsGetter(InstrumentClass target) throws InstrumentException {
        if (target.hasField("clientOptions")) {
            target.addGetter(ClientOptionsGetter.class, "clientOptions");
        }
    }

    public static class ChatCompletionServiceTransform implements TransformCallback {
        @Override
        public byte[] doInTransform(Instrumentor instrumentor, ClassLoader loader, String className, Class<?> classBeingRedefined, ProtectionDomain protectionDomain, byte[] classfileBuffer) throws InstrumentException {
            final InstrumentClass target = instrumentor.getInstrumentClass(loader, className, classfileBuffer);
            addClientOptionsGetter(target);

            final InstrumentMethod create = target.getDeclaredMethod("create", CREATE_PARAMS, REQUEST_OPTIONS);
            if (create != null) {
                create.addInterceptor(ChatCompletionCreateInterceptor.class);
            }
            final InstrumentMethod createStreaming = target.getDeclaredMethod("createStreaming", CREATE_PARAMS, REQUEST_OPTIONS);
            if (createStreaming != null) {
                createStreaming.addInterceptor(ChatCompletionCreateStreamingInterceptor.class);
            }
            return target.toBytecode();
        }
    }

    public static class ChatCompletionServiceAsyncTransform implements TransformCallback {
        @Override
        public byte[] doInTransform(Instrumentor instrumentor, ClassLoader loader, String className, Class<?> classBeingRedefined, ProtectionDomain protectionDomain, byte[] classfileBuffer) throws InstrumentException {
            final InstrumentClass target = instrumentor.getInstrumentClass(loader, className, classfileBuffer);
            addClientOptionsGetter(target);

            final InstrumentMethod create = target.getDeclaredMethod("create", CREATE_PARAMS, REQUEST_OPTIONS);
            if (create != null) {
                create.addInterceptor(ChatCompletionCreateAsyncInterceptor.class);
            }
            return target.toBytecode();
        }
    }

    public static class StreamResponseMapTransform implements TransformCallback {
        private final PluginLogger logger = PluginLogManager.getLogger(this.getClass());

        @Override
        public byte[] doInTransform(Instrumentor instrumentor, ClassLoader loader, String className, Class<?> classBeingRedefined, ProtectionDomain protectionDomain, byte[] classfileBuffer) throws InstrumentException {
            final InstrumentClass target = instrumentor.getInstrumentClass(loader, className, classfileBuffer);
            if (!target.hasField(STREAM_TRANSFORM_FIELD)) {
                // Layout changed: streaming falls back to the request event only.
                logger.info("{} has no {} field. OpenAI stream completion tracking disabled.", className, STREAM_TRANSFORM_FIELD);
                return null;
            }
            target.addField(OpenAiStreamStateAccessor.class);
            target.addGetter(StreamTransformGetter.class, STREAM_TRANSFORM_FIELD);
            target.addSetter(StreamTransformSetter.class, STREAM_TRANSFORM_FIELD, true);
            if (target.hasField(STREAM_SOURCE_FIELD)) {
                target.addGetter(StreamSourceGetter.class, STREAM_SOURCE_FIELD);
                target.addSetter(StreamSourceSetter.class, STREAM_SOURCE_FIELD, true);
            } else {
                // Layout changed: a stream that fails while it is read is recorded as closed, not as failed.
                logger.info("{} has no {} field. OpenAI stream failure tracking disabled.", className, STREAM_SOURCE_FIELD);
            }

            final InstrumentMethod stream = target.getDeclaredMethod("stream");
            if (stream != null) {
                stream.addInterceptor(StreamResponseStreamInterceptor.class);
            }
            final InstrumentMethod close = target.getDeclaredMethod("close");
            if (close != null) {
                close.addInterceptor(StreamResponseCloseInterceptor.class);
            }
            return target.toBytecode();
        }
    }

    @Override
    public void setTransformTemplate(MatchableTransformTemplate transformTemplate) {
        this.transformTemplate = transformTemplate;
    }
}
