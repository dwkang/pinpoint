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

import com.navercorp.pinpoint.common.trace.AnnotationKey;
import com.navercorp.pinpoint.common.trace.AnnotationKeyProvider;
import com.navercorp.pinpoint.common.trace.ServiceType;
import com.navercorp.pinpoint.common.trace.ServiceTypeProvider;

public final class AnthropicConstants {
    private AnthropicConstants() {
    }

    /** The request itself: terminal node in the server map, keyed by the base URL host. */
    public static final ServiceType ANTHROPIC = ServiceTypeProvider.getByName("ANTHROPIC");
    /**
     * Events recorded later through an AsyncContext (stream end, async future), and the HTTP send of an async call
     * on the SDK's own thread.
     */
    public static final ServiceType ANTHROPIC_INTERNAL = ServiceTypeProvider.getByName("ANTHROPIC_INTERNAL");

    /**
     * The scope of an async create: the RequestOptions it builds carry the call's AsyncContext to the SDK's HTTP
     * send, which runs on another thread.
     */
    public static final String ASYNC_CALL_SCOPE = "ANTHROPIC_ASYNC_CALL_SCOPE";

    /**
     * The scope of a streaming create: createStreaming calls the createStreaming of the raw-response API, and the
     * outermost of the two records the call.
     */
    public static final String STREAM_CALL_SCOPE = "ANTHROPIC_STREAM_CALL_SCOPE";

    // Names follow the OpenTelemetry GenAI semantic conventions where one exists (gen_ai.*, shared with the other
    // LLM SDK plugins and defined in commons AnnotationKey), and use an anthropic.* namespace for provider- or
    // Pinpoint-specific values (this plugin's type-provider.yml).
    public static final AnnotationKey PROVIDER_NAME = AnnotationKey.GEN_AI_PROVIDER_NAME;
    public static final AnnotationKey OPERATION_NAME = AnnotationKey.GEN_AI_OPERATION_NAME;
    public static final AnnotationKey REQUEST_MODEL = AnnotationKey.GEN_AI_REQUEST_MODEL;
    public static final AnnotationKey REQUEST_STREAM = AnnotationKey.GEN_AI_REQUEST_STREAM;
    public static final AnnotationKey RESPONSE_MODEL = AnnotationKey.GEN_AI_RESPONSE_MODEL;
    /** input_tokens + cache_read_input_tokens + cache_creation_input_tokens: every input token, as the semconv defines it. */
    public static final AnnotationKey USAGE_INPUT_TOKENS = AnnotationKey.GEN_AI_USAGE_INPUT_TOKENS;
    public static final AnnotationKey USAGE_OUTPUT_TOKENS = AnnotationKey.GEN_AI_USAGE_OUTPUT_TOKENS;
    /** cache_read_input_tokens */
    public static final AnnotationKey USAGE_CACHE_READ_INPUT_TOKENS = AnnotationKey.GEN_AI_USAGE_CACHE_READ_INPUT_TOKENS;
    /** cache_creation_input_tokens */
    public static final AnnotationKey USAGE_CACHE_WRITE_INPUT_TOKENS = AnnotationKey.GEN_AI_USAGE_CACHE_WRITE_INPUT_TOKENS;
    /** The stop_reason of the message. */
    public static final AnnotationKey RESPONSE_FINISH_REASONS = AnnotationKey.GEN_AI_RESPONSE_FINISH_REASONS;
    public static final AnnotationKey REQUEST_PARAMS = AnnotationKey.GEN_AI_REQUEST_PARAMS;
    public static final AnnotationKey RESPONSE_ID = AnnotationKey.GEN_AI_RESPONSE_ID;
    /** To the first content_block_delta. */
    public static final AnnotationKey RESPONSE_TIME_TO_FIRST_CHUNK = AnnotationKey.GEN_AI_RESPONSE_TIME_TO_FIRST_CHUNK;
    public static final AnnotationKey OPERATION_DURATION = AnnotationKey.GEN_AI_CLIENT_OPERATION_DURATION;
    public static final AnnotationKey STATUS = AnnotationKey.GEN_AI_STATUS;
    public static final AnnotationKey ERROR_TYPE = AnnotationKey.ERROR_TYPE;
    /** Number of tool_use content blocks: tool calls the application is asked to run. */
    public static final AnnotationKey RESPONSE_TOOL_USE = AnnotationKeyProvider.getByCode(430);
    public static final AnnotationKey STREAM_EVENTS = AnnotationKeyProvider.getByCode(431);

    /** gen_ai.provider.name and gen_ai.operation.name of every call. */
    public static final String GEN_AI_PROVIDER = "anthropic";
    public static final String GEN_AI_OPERATION_CHAT = "chat";

    public static final String STATUS_COMPLETED = "completed";
    /** The caller closed the stream before the message ended. */
    public static final String STATUS_CLOSED = "closed";
    public static final String STATUS_ERROR = "error";
}
