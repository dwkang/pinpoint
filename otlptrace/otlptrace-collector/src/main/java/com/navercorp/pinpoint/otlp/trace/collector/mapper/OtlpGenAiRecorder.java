/*
 * Copyright 2026 NAVER Corp.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.navercorp.pinpoint.otlp.trace.collector.mapper;

import com.navercorp.pinpoint.common.server.bo.AnnotationBo;
import com.navercorp.pinpoint.common.trace.AnnotationKey;
import com.navercorp.pinpoint.common.trace.attribute.AttributeValue;
import com.navercorp.pinpoint.common.trace.attribute.AttributeValueArray;
import com.navercorp.pinpoint.common.trace.attribute.AttributeValueBoolean;
import com.navercorp.pinpoint.common.trace.attribute.AttributeValueDouble;
import com.navercorp.pinpoint.common.trace.attribute.AttributeValueLong;
import com.navercorp.pinpoint.common.trace.attribute.AttributeValueString;
import com.navercorp.pinpoint.otlp.trace.collector.util.AttributeUtils;

import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.Consumer;

/**
 * Records the GenAI (LLM call) semconv attributes of a span as the structured gen_ai.* annotations
 * the LLM SDK plugins (openai-java, anthropic-java) record, so the server map, the filtered map and
 * the LLM statistics read an OTel LLM call with the same rule as a plugin's
 * ({@code LlmCallCompletion}: gen_ai.provider.name marks the event that completes the call).
 *
 * <ul>
 *   <li>412 gen_ai.provider.name: {@code gen_ai.provider.name}, then the deprecated
 *       {@code gen_ai.system} it replaced (Claude Code emits only the latter).</li>
 *   <li>413 gen_ai.operation.name, 421 gen_ai.request.model, 422 gen_ai.response.model: as is.</li>
 *   <li>414 gen_ai.request.stream: the request's boolean streaming flag.</li>
 *   <li>423 / 424 / 415 / 416 tokens (Long): the current semconv key, then the pre-rename semconv key
 *       ({@code prompt_tokens} / {@code completion_tokens}), then the bare key of Claude Code
 *       ({@code input_tokens} / {@code output_tokens} / {@code cache_read_tokens} /
 *       {@code cache_creation_tokens}). 423 follows the semconv meaning, input tokens including
 *       the cached ones: a bare {@code input_tokens} excludes them (Anthropic API semantics), so
 *       the resolved cache parts are added to it. The raw attributes keep the original values.</li>
 *   <li>425 gen_ai.response.finish_reasons: the string[] joined with commas, as the plugins record it.</li>
 *   <li>417 gen_ai.response.time_to_first_chunk (Double, seconds): the semconv attribute, then the
 *       bare {@code ttft_ms} of Claude Code converted from milliseconds.</li>
 *   <li>419 gen_ai.status: {@code "error"} when the span status is ERROR, else {@code "completed"}:
 *       an exported span has ended.</li>
 *   <li>420 error.type: as is.</li>
 * </ul>
 *
 * <p>Nothing is recorded on a span without a {@code gen_ai.}-prefixed attribute: the bare keys are
 * short, generic names a non-LLM instrumentation could use, and the status and error.type describe
 * an LLM call only on a GenAI span. Agent and tool spans (invoke_agent, execute_tool) carry GenAI
 * attributes too and get these annotations, but every reader of an LLM call first checks that the
 * event's ServiceType is an LLM one, so they add no link or call.</p>
 *
 * <p>Only the key actually consumed is added to {@code consumedKeys} (and thereby excluded from the
 * raw attribute list); a non-promoted variant — e.g. a total_tokens, a bare key next to its semconv
 * key, or a token carried as a string — survives as a raw attribute.</p>
 *
 * <p>The composed gen_ai.model / gen_ai.usage / gen_ai.ttft (409~411) recorded before are not
 * recorded any more: their values are these keys, and a call tree would show each of them twice.</p>
 */
public final class OtlpGenAiRecorder {

    static final String STATUS_COMPLETED = "completed";
    static final String STATUS_ERROR = "error";

    private static final String GEN_AI_KEY_PREFIX = "gen_ai.";

    private static final String[] PROVIDER_KEYS = {
            OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_PROVIDER_NAME,
            OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_SYSTEM,
    };
    private static final String[] INPUT_SEMCONV_KEYS = {
            OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_USAGE_INPUT_TOKENS,
            OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_USAGE_PROMPT_TOKENS,
    };
    private static final String[] OUTPUT_SEMCONV_KEYS = {
            OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_USAGE_OUTPUT_TOKENS,
            OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_USAGE_COMPLETION_TOKENS,
    };

    private static final long ABSENT = -1;

    private OtlpGenAiRecorder() {
    }

    /**
     * Records the structured gen_ai.* annotations of the attributes present; a span without GenAI
     * attributes is a no-op.
     *
     * @param error whether the span status is ERROR
     */
    public static void record(Consumer<AnnotationBo> sink, Map<String, AttributeValue> attributes,
                              boolean error, Set<String> consumedKeys) {
        if (!hasGenAiContext(attributes)) {
            return;
        }
        recordString(sink, AnnotationKey.GEN_AI_PROVIDER_NAME, attributes, consumedKeys, PROVIDER_KEYS);
        recordString(sink, AnnotationKey.GEN_AI_OPERATION_NAME, attributes, consumedKeys,
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_OPERATION_NAME);
        recordString(sink, AnnotationKey.GEN_AI_REQUEST_MODEL, attributes, consumedKeys,
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_REQUEST_MODEL);
        if (attributes.get(OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_REQUEST_STREAM) instanceof AttributeValueBoolean stream) {
            sink.accept(AnnotationBo.of(AnnotationKey.GEN_AI_REQUEST_STREAM.getCode(), stream.getBooleanValue()));
            consumedKeys.add(OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_REQUEST_STREAM);
        }
        recordString(sink, AnnotationKey.GEN_AI_RESPONSE_MODEL, attributes, consumedKeys,
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_RESPONSE_MODEL);

        final Token input = resolveToken(attributes, consumedKeys, INPUT_SEMCONV_KEYS, OtlpTraceConstants.ATTRIBUTE_KEY_INPUT_TOKENS);
        final Token output = resolveToken(attributes, consumedKeys, OUTPUT_SEMCONV_KEYS, OtlpTraceConstants.ATTRIBUTE_KEY_OUTPUT_TOKENS);
        final Token cacheRead = resolveToken(attributes, consumedKeys,
                new String[]{OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_USAGE_CACHE_READ_INPUT_TOKENS},
                OtlpTraceConstants.ATTRIBUTE_KEY_CACHE_READ_TOKENS);
        final Token cacheWrite = resolveToken(attributes, consumedKeys,
                new String[]{OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_USAGE_CACHE_WRITE_INPUT_TOKENS},
                OtlpTraceConstants.ATTRIBUTE_KEY_CACHE_CREATION_TOKENS);
        recordLong(sink, AnnotationKey.GEN_AI_USAGE_INPUT_TOKENS, normalizeInput(input, cacheRead, cacheWrite));
        recordLong(sink, AnnotationKey.GEN_AI_USAGE_OUTPUT_TOKENS, output.value());
        recordLong(sink, AnnotationKey.GEN_AI_USAGE_CACHE_READ_INPUT_TOKENS, cacheRead.value());
        recordLong(sink, AnnotationKey.GEN_AI_USAGE_CACHE_WRITE_INPUT_TOKENS, cacheWrite.value());

        final String finishReasons = finishReasons(attributes, consumedKeys);
        if (finishReasons != null) {
            sink.accept(AnnotationBo.of(AnnotationKey.GEN_AI_RESPONSE_FINISH_REASONS.getCode(), finishReasons));
        }
        final Double timeToFirstChunk = timeToFirstChunkSeconds(attributes, consumedKeys);
        if (timeToFirstChunk != null) {
            sink.accept(AnnotationBo.of(AnnotationKey.GEN_AI_RESPONSE_TIME_TO_FIRST_CHUNK.getCode(), timeToFirstChunk));
        }
        sink.accept(AnnotationBo.of(AnnotationKey.GEN_AI_STATUS.getCode(), error ? STATUS_ERROR : STATUS_COMPLETED));
        recordString(sink, AnnotationKey.ERROR_TYPE, attributes, consumedKeys, OtlpTraceConstants.ATTRIBUTE_KEY_ERROR_TYPE);
    }

    static boolean hasGenAiContext(Map<String, AttributeValue> attributes) {
        for (String key : attributes.keySet()) {
            if (key.startsWith(GEN_AI_KEY_PREFIX)) {
                return true;
            }
        }
        return false;
    }

    /**
     * {@code gen_ai.provider.name}, then {@code gen_ai.system}; {@code null} when neither is a
     * non-empty string. Consumes nothing.
     */
    static String getProvider(Map<String, AttributeValue> attributes) {
        return firstString(attributes, null, PROVIDER_KEYS);
    }

    /**
     * Semconv meaning of the input tokens: including the cached ones. A bare Claude Code
     * {@code input_tokens} excludes them (Anthropic API semantics), so the resolved cache parts
     * are added back; a semconv-sourced input already includes them and is left as is.
     */
    private static long normalizeInput(Token input, Token cacheRead, Token cacheWrite) {
        if (input.absent() || !input.bare()) {
            return input.value();
        }
        long normalized = input.value();
        if (!cacheRead.absent()) {
            normalized += cacheRead.value();
        }
        if (!cacheWrite.absent()) {
            normalized += cacheWrite.value();
        }
        return normalized;
    }

    /**
     * A resolved token count and whether it came from a bare (nonstandard) key — the bare keys
     * carry the Anthropic token semantics, the semconv keys the OTel ones.
     */
    private record Token(long value, boolean bare) {
        private static final Token NONE = new Token(ABSENT, false);

        boolean absent() {
            return value == ABSENT;
        }
    }

    private static Token resolveToken(Map<String, AttributeValue> attributes, Set<String> consumedKeys,
                                      String[] semconvKeys, String bareKey) {
        final long semconv = firstLong(attributes, consumedKeys, semconvKeys);
        if (semconv != ABSENT) {
            return new Token(semconv, false);
        }
        final long bare = firstLong(attributes, consumedKeys, bareKey);
        if (bare == ABSENT) {
            return Token.NONE;
        }
        return new Token(bare, true);
    }

    private static String finishReasons(Map<String, AttributeValue> attributes, Set<String> consumedKeys) {
        final String key = OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_RESPONSE_FINISH_REASONS;
        final AttributeValue value = attributes.get(key);
        String reasons = null;
        if (value instanceof AttributeValueArray array && !array.getArrayValue().isEmpty()) {
            final StringJoiner joiner = new StringJoiner(",");
            for (AttributeValue reason : array.getArrayValue()) {
                joiner.add(String.valueOf(reason.getValue()));
            }
            reasons = joiner.toString();
        } else if (value instanceof AttributeValueString string && !string.getStringValue().isEmpty()) {
            reasons = string.getStringValue();
        }
        if (reasons != null) {
            consumedKeys.add(key);
        }
        return reasons;
    }

    private static Double timeToFirstChunkSeconds(Map<String, AttributeValue> attributes, Set<String> consumedKeys) {
        final String semconvKey = OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_RESPONSE_TIME_TO_FIRST_CHUNK;
        final AttributeValue seconds = attributes.get(semconvKey);
        // a whole number of seconds arrives as an int from SDKs that encode numbers by value (OTel JS)
        final double value = seconds instanceof AttributeValueDouble doubleValue ? doubleValue.getDoubleValue()
                : seconds instanceof AttributeValueLong longValue ? longValue.getLongValue()
                : ABSENT;
        if (value >= 0) {
            consumedKeys.add(semconvKey);
            return value;
        }
        final long millis = firstLong(attributes, consumedKeys, OtlpTraceConstants.ATTRIBUTE_KEY_TTFT_MS);
        if (millis == ABSENT) {
            return null;
        }
        return millis / 1000d;
    }

    private static void recordString(Consumer<AnnotationBo> sink, AnnotationKey annotationKey,
                                     Map<String, AttributeValue> attributes, Set<String> consumedKeys, String... keys) {
        final String value = firstString(attributes, consumedKeys, keys);
        if (value != null) {
            sink.accept(AnnotationBo.of(annotationKey.getCode(), value));
        }
    }

    private static void recordLong(Consumer<AnnotationBo> sink, AnnotationKey annotationKey, long value) {
        if (value != ABSENT) {
            sink.accept(AnnotationBo.of(annotationKey.getCode(), value));
        }
    }

    private static String firstString(Map<String, AttributeValue> attributes, Set<String> consumedKeys, String... keys) {
        for (String key : keys) {
            final String value = AttributeUtils.getAttributeStringValue(attributes, key, null);
            if (value != null && !value.isEmpty()) {
                if (consumedKeys != null) {
                    consumedKeys.add(key);
                }
                return value;
            }
        }
        return null;
    }

    private static long firstLong(Map<String, AttributeValue> attributes, Set<String> consumedKeys, String... keys) {
        for (String key : keys) {
            final long value = AttributeUtils.getAttributeIntValue(attributes, key, ABSENT);
            if (value >= 0) {
                consumedKeys.add(key);
                return value;
            }
        }
        return ABSENT;
    }
}
