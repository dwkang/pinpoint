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
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class OtlpGenAiRecorderTest {

    private final List<AnnotationBo> annotations = new ArrayList<>();
    private final Set<String> consumedKeys = new HashSet<>();

    private static final String GEN_AI_SYSTEM = OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_SYSTEM;

    private void record(Map<String, AttributeValue> attributes) {
        OtlpGenAiRecorder.record(annotations::add, attributes, false, consumedKeys);
    }

    private Object value(AnnotationKey key) {
        return annotations.stream()
                .filter(a -> a.getKey() == key.getCode())
                .map(AnnotationBo::getValue)
                .findFirst()
                .orElse(null);
    }

    private List<Integer> keys() {
        return annotations.stream().map(AnnotationBo::getKey).toList();
    }

    // =======================================================================
    // provider / operation / models
    // =======================================================================

    @Test
    void provider_providerNameWinsOverSystem() {
        record(Map.of(
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_PROVIDER_NAME, AttributeValue.of("openai"),
                GEN_AI_SYSTEM, AttributeValue.of("openai.legacy")));

        assertThat(value(AnnotationKey.GEN_AI_PROVIDER_NAME)).isEqualTo("openai");
        // the losing deprecated key survives as a raw attribute
        assertThat(consumedKeys).containsExactly(OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_PROVIDER_NAME);
    }

    @Test
    void provider_deprecatedSystemFallback() {
        // Claude Code shape: gen_ai.system only
        record(Map.of(GEN_AI_SYSTEM, AttributeValue.of("anthropic")));

        assertThat(value(AnnotationKey.GEN_AI_PROVIDER_NAME)).isEqualTo("anthropic");
        assertThat(consumedKeys).containsExactly(GEN_AI_SYSTEM);
    }

    @Test
    void operationAndModels_recordedApart() {
        record(Map.of(
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_OPERATION_NAME, AttributeValue.of("chat"),
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_REQUEST_MODEL, AttributeValue.of("gpt-4o"),
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_RESPONSE_MODEL, AttributeValue.of("gpt-4o-2024-08-06")));

        assertThat(value(AnnotationKey.GEN_AI_OPERATION_NAME)).isEqualTo("chat");
        assertThat(value(AnnotationKey.GEN_AI_REQUEST_MODEL)).isEqualTo("gpt-4o");
        assertThat(value(AnnotationKey.GEN_AI_RESPONSE_MODEL)).isEqualTo("gpt-4o-2024-08-06");
        assertThat(consumedKeys).containsExactlyInAnyOrder(
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_OPERATION_NAME,
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_REQUEST_MODEL,
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_RESPONSE_MODEL);
    }

    @Test
    void operation_absentNotRecorded() {
        record(Map.of(OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_REQUEST_MODEL, AttributeValue.of("claude-sonnet-4-5")));

        assertThat(value(AnnotationKey.GEN_AI_OPERATION_NAME)).isNull();
        assertThat(value(AnnotationKey.GEN_AI_RESPONSE_MODEL)).isNull();
        assertThat(value(AnnotationKey.GEN_AI_REQUEST_STREAM)).isNull();
    }

    @Test
    void requestStreamPromotesTrue() {
        assertRequestStream(true);
    }

    @Test
    void requestStreamPromotesFalse() {
        assertRequestStream(false);
    }

    private void assertRequestStream(boolean stream) {
        String key = OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_REQUEST_STREAM;
        record(Map.of(key, AttributeValue.of(stream)));
        assertThat(value(AnnotationKey.GEN_AI_REQUEST_STREAM)).isEqualTo(stream);
        assertThat(consumedKeys).contains(key);
    }

    @Test
    void requestStreamKeepsOtherTypesAsRawAttributes() {
        String key = OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_REQUEST_STREAM;
        record(Map.of(key, AttributeValue.of("true")));
        assertThat(value(AnnotationKey.GEN_AI_REQUEST_STREAM)).isNull();
        assertThat(consumedKeys).doesNotContain(key);
    }

    @Test
    void model_emptyStringNotPromoted() {
        record(Map.of(OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_REQUEST_MODEL, AttributeValue.of("")));

        assertThat(value(AnnotationKey.GEN_AI_REQUEST_MODEL)).isNull();
        assertThat(consumedKeys).isEmpty();
    }

    // =======================================================================
    // tokens — key ladder and the semconv meaning of the input tokens
    // =======================================================================

    @Test
    void tokens_claudeCodeBareKeys_inputIncludesCache() {
        record(Map.of(
                GEN_AI_SYSTEM, AttributeValue.of("anthropic"),
                OtlpTraceConstants.ATTRIBUTE_KEY_INPUT_TOKENS, AttributeValue.of(1200L),
                OtlpTraceConstants.ATTRIBUTE_KEY_OUTPUT_TOKENS, AttributeValue.of(340L),
                OtlpTraceConstants.ATTRIBUTE_KEY_CACHE_READ_TOKENS, AttributeValue.of(5000L),
                OtlpTraceConstants.ATTRIBUTE_KEY_CACHE_CREATION_TOKENS, AttributeValue.of(0L)));

        // the bare Anthropic-style input_tokens excludes the cached tokens: 1200 + 5000 + 0
        assertThat(value(AnnotationKey.GEN_AI_USAGE_INPUT_TOKENS)).isEqualTo(6200L);
        assertThat(value(AnnotationKey.GEN_AI_USAGE_OUTPUT_TOKENS)).isEqualTo(340L);
        assertThat(value(AnnotationKey.GEN_AI_USAGE_CACHE_READ_INPUT_TOKENS)).isEqualTo(5000L);
        // zero is a legitimate value
        assertThat(value(AnnotationKey.GEN_AI_USAGE_CACHE_WRITE_INPUT_TOKENS)).isEqualTo(0L);
        assertThat(consumedKeys).contains(
                OtlpTraceConstants.ATTRIBUTE_KEY_INPUT_TOKENS,
                OtlpTraceConstants.ATTRIBUTE_KEY_OUTPUT_TOKENS,
                OtlpTraceConstants.ATTRIBUTE_KEY_CACHE_READ_TOKENS,
                OtlpTraceConstants.ATTRIBUTE_KEY_CACHE_CREATION_TOKENS);
    }

    @Test
    void tokens_semconvInputAlreadyIncludesCache() {
        record(Map.of(
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_USAGE_INPUT_TOKENS, AttributeValue.of(6200L),
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_USAGE_OUTPUT_TOKENS, AttributeValue.of(340L),
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_USAGE_CACHE_READ_INPUT_TOKENS, AttributeValue.of(5000L)));

        assertThat(value(AnnotationKey.GEN_AI_USAGE_INPUT_TOKENS)).isEqualTo(6200L);
        assertThat(value(AnnotationKey.GEN_AI_USAGE_CACHE_READ_INPUT_TOKENS)).isEqualTo(5000L);
    }

    @Test
    void tokens_bareInputWithSemconvCache_inputAdjusted() {
        record(Map.of(
                GEN_AI_SYSTEM, AttributeValue.of("anthropic"),
                OtlpTraceConstants.ATTRIBUTE_KEY_INPUT_TOKENS, AttributeValue.of(1200L),
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_USAGE_CACHE_READ_INPUT_TOKENS, AttributeValue.of(5000L)));

        assertThat(value(AnnotationKey.GEN_AI_USAGE_INPUT_TOKENS)).isEqualTo(6200L);
    }

    @Test
    void tokens_semconvWinsOverBare_onlyWinnerConsumed() {
        record(Map.of(
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_USAGE_INPUT_TOKENS, AttributeValue.of(100L),
                OtlpTraceConstants.ATTRIBUTE_KEY_INPUT_TOKENS, AttributeValue.of(999L)));

        assertThat(value(AnnotationKey.GEN_AI_USAGE_INPUT_TOKENS)).isEqualTo(100L);
        assertThat(consumedKeys).containsExactly(OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_USAGE_INPUT_TOKENS);
    }

    @Test
    void tokens_preRenameSemconvLadder() {
        record(Map.of(
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_USAGE_PROMPT_TOKENS, AttributeValue.of(70L),
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_USAGE_COMPLETION_TOKENS, AttributeValue.of(30L),
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_USAGE_CACHE_CREATION_INPUT_TOKENS, AttributeValue.of(20L)));

        assertThat(value(AnnotationKey.GEN_AI_USAGE_INPUT_TOKENS)).isEqualTo(70L);
        assertThat(value(AnnotationKey.GEN_AI_USAGE_OUTPUT_TOKENS)).isEqualTo(30L);
        assertThat(value(AnnotationKey.GEN_AI_USAGE_CACHE_WRITE_INPUT_TOKENS)).isEqualTo(20L);
        assertThat(consumedKeys).contains(OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_USAGE_CACHE_CREATION_INPUT_TOKENS);
    }

    @Test
    void tokens_totalOnlyStaysRaw() {
        record(Map.of("gen_ai.usage.total_tokens", AttributeValue.of(410L)));

        assertThat(value(AnnotationKey.GEN_AI_USAGE_INPUT_TOKENS)).isNull();
        assertThat(value(AnnotationKey.GEN_AI_USAGE_OUTPUT_TOKENS)).isNull();
        assertThat(consumedKeys).isEmpty();
    }

    @Test
    void tokens_stringTypedNotPromoted() {
        record(Map.of(
                GEN_AI_SYSTEM, AttributeValue.of("anthropic"),
                OtlpTraceConstants.ATTRIBUTE_KEY_INPUT_TOKENS, AttributeValue.of("1200")));

        assertThat(value(AnnotationKey.GEN_AI_USAGE_INPUT_TOKENS)).isNull();
        assertThat(consumedKeys).doesNotContain(OtlpTraceConstants.ATTRIBUTE_KEY_INPUT_TOKENS);
    }

    // =======================================================================
    // finish reasons / time to first chunk
    // =======================================================================

    @Test
    void finishReasons_arrayJoinedWithCommas() {
        record(Map.of(OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_RESPONSE_FINISH_REASONS,
                AttributeValue.of(AttributeValue.of("stop"), AttributeValue.of("length"))));

        assertThat(value(AnnotationKey.GEN_AI_RESPONSE_FINISH_REASONS)).isEqualTo("stop,length");
        assertThat(consumedKeys).containsExactly(OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_RESPONSE_FINISH_REASONS);
    }

    @Test
    void finishReasons_singleStringAsIs() {
        record(Map.of(OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_RESPONSE_FINISH_REASONS, AttributeValue.of("end_turn")));

        assertThat(value(AnnotationKey.GEN_AI_RESPONSE_FINISH_REASONS)).isEqualTo("end_turn");
    }

    @Test
    void finishReasons_emptyArrayNotPromoted() {
        record(Map.of(OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_RESPONSE_FINISH_REASONS, AttributeValue.of(List.of())));

        assertThat(value(AnnotationKey.GEN_AI_RESPONSE_FINISH_REASONS)).isNull();
        assertThat(consumedKeys).isEmpty();
    }

    @Test
    void timeToFirstChunk_semconvSeconds() {
        record(Map.of(OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_RESPONSE_TIME_TO_FIRST_CHUNK, AttributeValue.of(0.25d)));

        assertThat(value(AnnotationKey.GEN_AI_RESPONSE_TIME_TO_FIRST_CHUNK)).isEqualTo(0.25d);
        assertThat(consumedKeys).containsExactly(OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_RESPONSE_TIME_TO_FIRST_CHUNK);
    }

    @Test
    void timeToFirstChunk_semconvWholeSecondsAsInt() {
        record(Map.of(OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_RESPONSE_TIME_TO_FIRST_CHUNK, AttributeValue.of(2L)));

        assertThat(value(AnnotationKey.GEN_AI_RESPONSE_TIME_TO_FIRST_CHUNK)).isEqualTo(2.0d);
    }

    @Test
    void timeToFirstChunk_bareMillisInSeconds() {
        record(Map.of(
                GEN_AI_SYSTEM, AttributeValue.of("anthropic"),
                OtlpTraceConstants.ATTRIBUTE_KEY_TTFT_MS, AttributeValue.of(2659L)));

        assertThat(value(AnnotationKey.GEN_AI_RESPONSE_TIME_TO_FIRST_CHUNK)).isEqualTo(2.659d);
        assertThat(consumedKeys).contains(OtlpTraceConstants.ATTRIBUTE_KEY_TTFT_MS);
    }

    @Test
    void timeToFirstChunk_semconvWinsOverBare() {
        record(Map.of(
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_RESPONSE_TIME_TO_FIRST_CHUNK, AttributeValue.of(0.5d),
                OtlpTraceConstants.ATTRIBUTE_KEY_TTFT_MS, AttributeValue.of(2659L)));

        assertThat(value(AnnotationKey.GEN_AI_RESPONSE_TIME_TO_FIRST_CHUNK)).isEqualTo(0.5d);
        assertThat(consumedKeys).doesNotContain(OtlpTraceConstants.ATTRIBUTE_KEY_TTFT_MS);
    }

    @Test
    void timeToFirstChunk_stringTypedNotPromoted() {
        record(Map.of(
                GEN_AI_SYSTEM, AttributeValue.of("anthropic"),
                OtlpTraceConstants.ATTRIBUTE_KEY_TTFT_MS, AttributeValue.of("2659")));

        assertThat(value(AnnotationKey.GEN_AI_RESPONSE_TIME_TO_FIRST_CHUNK)).isNull();
    }

    // =======================================================================
    // status / error.type
    // =======================================================================

    @Test
    void status_completedUnlessSpanError() {
        record(Map.of(GEN_AI_SYSTEM, AttributeValue.of("anthropic")));

        assertThat(value(AnnotationKey.GEN_AI_STATUS)).isEqualTo("completed");
    }

    @Test
    void status_errorAndErrorType() {
        OtlpGenAiRecorder.record(annotations::add, Map.of(
                GEN_AI_SYSTEM, AttributeValue.of("openai"),
                OtlpTraceConstants.ATTRIBUTE_KEY_ERROR_TYPE, AttributeValue.of("RateLimitError")), true, consumedKeys);

        assertThat(value(AnnotationKey.GEN_AI_STATUS)).isEqualTo("error");
        assertThat(value(AnnotationKey.ERROR_TYPE)).isEqualTo("RateLimitError");
    }

    // =======================================================================
    // GenAI context
    // =======================================================================

    @Test
    void noOp_withoutGenAiAttributes() {
        // bare names and error.type are generic: without any gen_ai.* attribute nothing is recorded
        OtlpGenAiRecorder.record(annotations::add, Map.of(
                OtlpTraceConstants.ATTRIBUTE_KEY_INPUT_TOKENS, AttributeValue.of(1200L),
                OtlpTraceConstants.ATTRIBUTE_KEY_TTFT_MS, AttributeValue.of(2659L),
                OtlpTraceConstants.ATTRIBUTE_KEY_ERROR_TYPE, AttributeValue.of("500"),
                "http.method", AttributeValue.of("GET")), true, consumedKeys);

        assertThat(annotations).isEmpty();
        assertThat(consumedKeys).isEmpty();
    }

    @Test
    void claudeCodeLlmRequest_eachValueOnce_noSummaryKeys() {
        record(Map.of(
                GEN_AI_SYSTEM, AttributeValue.of("anthropic"),
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_REQUEST_MODEL, AttributeValue.of("claude-sonnet-4-5"),
                OtlpTraceConstants.ATTRIBUTE_KEY_INPUT_TOKENS, AttributeValue.of(3L),
                OtlpTraceConstants.ATTRIBUTE_KEY_OUTPUT_TOKENS, AttributeValue.of(7L),
                OtlpTraceConstants.ATTRIBUTE_KEY_TTFT_MS, AttributeValue.of(812L)));

        assertThat(keys()).containsExactly(
                AnnotationKey.GEN_AI_PROVIDER_NAME.getCode(),
                AnnotationKey.GEN_AI_REQUEST_MODEL.getCode(),
                AnnotationKey.GEN_AI_USAGE_INPUT_TOKENS.getCode(),
                AnnotationKey.GEN_AI_USAGE_OUTPUT_TOKENS.getCode(),
                AnnotationKey.GEN_AI_RESPONSE_TIME_TO_FIRST_CHUNK.getCode(),
                AnnotationKey.GEN_AI_STATUS.getCode());
        assertThat(keys()).doesNotContain(
                AnnotationKey.GEN_AI_MODEL.getCode(),
                AnnotationKey.GEN_AI_USAGE.getCode(),
                AnnotationKey.GEN_AI_TTFT.getCode());
    }
}
