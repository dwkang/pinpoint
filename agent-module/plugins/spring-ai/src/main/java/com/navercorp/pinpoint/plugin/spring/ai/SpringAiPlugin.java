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

package com.navercorp.pinpoint.plugin.spring.ai;

import com.navercorp.pinpoint.bootstrap.instrument.InstrumentClass;
import com.navercorp.pinpoint.bootstrap.instrument.InstrumentException;
import com.navercorp.pinpoint.bootstrap.instrument.InstrumentMethod;
import com.navercorp.pinpoint.bootstrap.instrument.Instrumentor;
import com.navercorp.pinpoint.bootstrap.instrument.transformer.MatchableTransformTemplate;
import com.navercorp.pinpoint.bootstrap.instrument.transformer.MatchableTransformTemplateAware;
import com.navercorp.pinpoint.bootstrap.instrument.transformer.TransformCallback;
import com.navercorp.pinpoint.bootstrap.instrument.transformer.TransformCallbackParametersBuilder;
import com.navercorp.pinpoint.bootstrap.logging.PluginLogManager;
import com.navercorp.pinpoint.bootstrap.logging.PluginLogger;
import com.navercorp.pinpoint.bootstrap.plugin.ProfilerPlugin;
import com.navercorp.pinpoint.bootstrap.plugin.ProfilerPluginSetupContext;
import com.navercorp.pinpoint.plugin.spring.ai.interceptor.ApiConstructorInterceptor;
import com.navercorp.pinpoint.plugin.spring.ai.interceptor.ChatModelCallInterceptor;
import com.navercorp.pinpoint.plugin.spring.ai.interceptor.ToolCallbackCallInterceptor;

import java.security.ProtectionDomain;

import static com.navercorp.pinpoint.common.util.VarArgs.va;

/**
 * Pinpoint plugin for the chat models of Spring AI 2.x.
 * <p>
 * A synchronous chat call is recorded as one LLM call on the span event of the model's {@code internalCall}, which
 * sends one model request in Spring AI 2.x (the tool loop runs in ChatClient's ToolCallingAdvisor). The event takes the
 * service type of the provider's SDK plugin, so the call is the same server map node, and the same LLM statistics, as
 * a call made with the SDK itself. The models of the providers without an SDK plugin (Ollama, Mistral AI, DeepSeek)
 * send with an {@code *Api} class of Spring AI and take the generic LLM type.
 * <p>
 * Only Spring AI classes are transformed: a class takes one transformer, and the SDK classes belong to the openai-java
 * and anthropic-java plugins. Streams are not recorded here: Spring AI does not see a stream that ends in an error or is
 * cancelled.
 * <p>
 * The tools that Spring AI runs for the model are events of the call tree ({@code SPRING_AI_TOOL}), between the model
 * requests, with the tool's name.
 */
public class SpringAiPlugin implements ProfilerPlugin, MatchableTransformTemplateAware {
    static final String PROMPT = "org.springframework.ai.chat.prompt.Prompt";
    static final String CHAT_RESPONSE = "org.springframework.ai.chat.model.ChatResponse";
    static final String TOOL_CONTEXT = "org.springframework.ai.chat.model.ToolContext";
    /** The field of a Spring AI 1.x model that decides whether its internalCall runs the tool calls. */
    static final String TOOL_EXECUTION_PREDICATE_FIELD = "toolExecutionEligibilityPredicate";

    private final PluginLogger logger = PluginLogManager.getLogger(this.getClass());
    private MatchableTransformTemplate transformTemplate;

    @Override
    public void setup(ProfilerPluginSetupContext context) {
        if (!context.getConfig().readBoolean("profiler.spring.ai.enable", true)) {
            logger.info("Disable {}", this.getClass().getSimpleName());
            return;
        }
        for (SpringAiChatModel model : SpringAiChatModel.values()) {
            transformTemplate.transform(model.className(), ChatModelTransform.class,
                    TransformCallbackParametersBuilder.newBuilder().addString(model.name()).build());
            if (model.apiClassName() != null) {
                transformTemplate.transform(model.apiClassName(), ApiTransform.class);
            }
        }
        transformTemplate.transform("org.springframework.ai.tool.method.MethodToolCallback", ToolCallbackTransform.class);
        transformTemplate.transform("org.springframework.ai.tool.function.FunctionToolCallback", ToolCallbackTransform.class);
    }

    /**
     * The tool callbacks of methods ({@code @Tool}) and of functions: {@code call(String)} delegates to the call with a
     * ToolContext, which the ToolCallingManager calls.
     */
    public static class ToolCallbackTransform implements TransformCallback {
        @Override
        public byte[] doInTransform(Instrumentor instrumentor, ClassLoader loader, String className, Class<?> classBeingRedefined, ProtectionDomain protectionDomain, byte[] classfileBuffer) throws InstrumentException {
            final InstrumentClass target = instrumentor.getInstrumentClass(loader, className, classfileBuffer);
            final InstrumentMethod call = target.getDeclaredMethod("call", "java.lang.String", TOOL_CONTEXT);
            if (call == null) {
                return null;
            }
            call.addInterceptor(ToolCallbackCallInterceptor.class);
            return target.toBytecode();
        }
    }

    /**
     * The {@code *Api} class that a model without an SDK client sends with: it keeps the base URL only inside its
     * RestClient and WebClient, so the constructor's is kept on the instance for the model's destination.
     */
    public static class ApiTransform implements TransformCallback {
        @Override
        public byte[] doInTransform(Instrumentor instrumentor, ClassLoader loader, String className, Class<?> classBeingRedefined, ProtectionDomain protectionDomain, byte[] classfileBuffer) throws InstrumentException {
            final InstrumentClass target = instrumentor.getInstrumentClass(loader, className, classfileBuffer);
            target.addField(SpringAiBaseUrlAccessor.class);
            for (InstrumentMethod constructor : target.getDeclaredConstructors()) {
                constructor.addInterceptor(ApiConstructorInterceptor.class);
            }
            return target.toBytecode();
        }
    }

    public static class ChatModelTransform implements TransformCallback {
        private final PluginLogger logger = PluginLogManager.getLogger(this.getClass());
        private final SpringAiChatModel model;

        public ChatModelTransform(String model) {
            this.model = SpringAiChatModel.valueOf(model);
        }

        @Override
        public byte[] doInTransform(Instrumentor instrumentor, ClassLoader loader, String className, Class<?> classBeingRedefined, ProtectionDomain protectionDomain, byte[] classfileBuffer) throws InstrumentException {
            final InstrumentClass target = instrumentor.getInstrumentClass(loader, className, classfileBuffer);
            // Spring AI 1.x: internalCall also runs the tool calls and the next request, decided by the predicate, so it
            // is not one model request. Its OpenAI and Anthropic models have no SDK client either.
            if (!target.hasField(model.clientField()) || target.hasField(TOOL_EXECUTION_PREDICATE_FIELD)) {
                logger.info("{} is a model of Spring AI 1.x. Not traced.", className);
                return null;
            }
            final InstrumentMethod internalCall = target.getDeclaredMethod("internalCall", PROMPT, CHAT_RESPONSE);
            if (internalCall == null) {
                logger.info("{} has no internalCall({}, {}). Not traced.", className, PROMPT, CHAT_RESPONSE);
                return null;
            }
            internalCall.addInterceptor(ChatModelCallInterceptor.class, va(model.name()));
            return target.toBytecode();
        }
    }

    @Override
    public void setTransformTemplate(MatchableTransformTemplate transformTemplate) {
        this.transformTemplate = transformTemplate;
    }
}
