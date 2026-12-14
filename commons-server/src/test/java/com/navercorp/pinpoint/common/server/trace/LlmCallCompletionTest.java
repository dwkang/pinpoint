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

package com.navercorp.pinpoint.common.server.trace;

import com.navercorp.pinpoint.common.server.bo.AnnotationBo;
import com.navercorp.pinpoint.common.server.bo.ExceptionInfo;
import com.navercorp.pinpoint.common.server.bo.SpanEventBo;
import com.navercorp.pinpoint.common.trace.AnnotationKey;
import com.navercorp.pinpoint.common.trace.ServiceType;
import com.navercorp.pinpoint.common.trace.ServiceTypeFactory;
import com.navercorp.pinpoint.common.trace.ServiceTypeProperty;
import com.navercorp.pinpoint.loader.service.ServiceTypeRegistryService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LlmCallCompletionTest {

    private static final long BASE_TIME = 1_700_000_000_000L;

    private static final ServiceType OPENAI = ServiceTypeFactory.of(3100, "OPENAI",
            ServiceTypeProperty.TERMINAL, ServiceTypeProperty.RECORD_STATISTICS, ServiceTypeProperty.INCLUDE_DESTINATION_ID);
    private static final ServiceType OPENAI_INTERNAL = ServiceTypeFactory.of(3101, "OPENAI_INTERNAL", "OPENAI");

    @Test
    void synchronousCall() {
        SpanEventBo request = newSpanEvent(20, 800,
                annotation(AnnotationKey.GEN_AI_REQUEST_MODEL, "gpt-4o-mini"),
                annotation(AnnotationKey.GEN_AI_PROVIDER_NAME, "openai"),
                annotation(AnnotationKey.GEN_AI_STATUS, "completed"));

        LlmCallCompletion call = LlmCallCompletion.read(request);

        assertThat(call).isNotNull();
        assertThat(call.provider()).isEqualTo("openai");
        // the event spans the call
        assertThat(call.elapsed()).isEqualTo(800);
        assertThat(call.startTime(BASE_TIME)).isEqualTo(BASE_TIME + 20);
        assertThat(call.status()).isEqualTo("COMPLETED");
        assertThat(call.isError()).isFalse();
    }

    @Test
    void synchronousCallThatThrew() {
        SpanEventBo request = newSpanEvent(20, 150,
                annotation(AnnotationKey.GEN_AI_PROVIDER_NAME, "anthropic"),
                annotation(AnnotationKey.GEN_AI_STATUS, "error"),
                annotation(AnnotationKey.ERROR_TYPE, "com.anthropic.errors.RateLimitException"));
        request.setExceptionInfo(new ExceptionInfo(7, "429"));

        LlmCallCompletion call = LlmCallCompletion.read(request);

        assertThat(call.elapsed()).isEqualTo(150);
        assertThat(call.status()).isEqualTo("ERROR");
        assertThat(call.isError()).isTrue();
    }

    @Test
    void anExceptionWithoutAStatusIsAFailure() {
        SpanEventBo request = newSpanEvent(20, 10,
                annotation(AnnotationKey.GEN_AI_PROVIDER_NAME, "openai"));
        request.setExceptionInfo(new ExceptionInfo(7, "timeout"));

        LlmCallCompletion call = LlmCallCompletion.read(request);

        assertThat(call.status()).isEqualTo("ERROR");
        assertThat(call.isError()).isTrue();
    }

    @Test
    void streamCompleted() {
        // starts when the stream ends, 1.5 s after the request
        SpanEventBo completion = newSpanEvent(1520, 1,
                annotation(AnnotationKey.GEN_AI_PROVIDER_NAME, "openai"),
                annotation(AnnotationKey.GEN_AI_REQUEST_STREAM, true),
                annotation(AnnotationKey.GEN_AI_STATUS, "completed"),
                annotation(AnnotationKey.GEN_AI_RESPONSE_TIME_TO_FIRST_CHUNK, 0.25),
                annotation(AnnotationKey.GEN_AI_CLIENT_OPERATION_DURATION, 1.5));

        LlmCallCompletion call = LlmCallCompletion.read(completion);

        assertThat(call.elapsed()).isEqualTo(1500);
        assertThat(call.startTime(BASE_TIME)).isEqualTo(BASE_TIME + 20);
        assertThat(call.status()).isEqualTo("COMPLETED");
        assertThat(call.isError()).isFalse();
    }

    @Test
    void streamClosedByTheCaller() {
        SpanEventBo completion = newSpanEvent(400, 1,
                annotation(AnnotationKey.GEN_AI_PROVIDER_NAME, "openai"),
                annotation(AnnotationKey.GEN_AI_REQUEST_STREAM, true),
                annotation(AnnotationKey.GEN_AI_STATUS, "closed"),
                annotation(AnnotationKey.GEN_AI_CLIENT_OPERATION_DURATION, 0.3));

        LlmCallCompletion call = LlmCallCompletion.read(completion);

        assertThat(call.elapsed()).isEqualTo(300);
        assertThat(call.startTime(BASE_TIME)).isEqualTo(BASE_TIME + 100);
        assertThat(call.status()).isEqualTo("CLOSED");
        assertThat(call.isError()).isFalse();
    }

    @Test
    void streamNotObserved() {
        // profiler.openai.stream.enable=false: recorded on the request event, without a status
        SpanEventBo request = newSpanEvent(500, 200,
                annotation(AnnotationKey.GEN_AI_REQUEST_MODEL, "gpt-4o"),
                annotation(AnnotationKey.GEN_AI_PROVIDER_NAME, "openai"),
                annotation(AnnotationKey.GEN_AI_REQUEST_STREAM, true));

        LlmCallCompletion call = LlmCallCompletion.read(request);

        assertThat(call.elapsed()).isEqualTo(200);
        assertThat(call.startTime(BASE_TIME)).isEqualTo(BASE_TIME + 500);
        assertThat(call.status()).isEqualTo("UNKNOWN");
        assertThat(call.isError()).isFalse();
    }

    @Test
    void asynchronousCall() {
        // a span chunk event, relative to the chunk's key time
        SpanEventBo completion = newSpanEvent(0, 1,
                annotation(AnnotationKey.GEN_AI_PROVIDER_NAME, "anthropic"),
                annotation(AnnotationKey.GEN_AI_STATUS, "completed"),
                annotation(AnnotationKey.GEN_AI_CLIENT_OPERATION_DURATION, 2.345));

        LlmCallCompletion call = LlmCallCompletion.read(completion);

        assertThat(call.elapsed()).isEqualTo(2345);
        assertThat(call.startTime(BASE_TIME)).isEqualTo(BASE_TIME - 2345);
        assertThat(call.status()).isEqualTo("COMPLETED");
        assertThat(call.isError()).isFalse();
    }

    @Test
    void asynchronousCallThatFailed() {
        // the future failed: gen_ai.status alone marks the error, without the exception the plugin also records
        SpanEventBo completion = newSpanEvent(0, 1,
                annotation(AnnotationKey.GEN_AI_PROVIDER_NAME, "openai"),
                annotation(AnnotationKey.GEN_AI_STATUS, "error"),
                annotation(AnnotationKey.ERROR_TYPE, "com.openai.errors.InternalServerException"),
                annotation(AnnotationKey.GEN_AI_CLIENT_OPERATION_DURATION, 0.75));

        LlmCallCompletion call = LlmCallCompletion.read(completion);

        assertThat(call.elapsed()).isEqualTo(750);
        assertThat(call.status()).isEqualTo("ERROR");
        assertThat(call.isError()).isTrue();
    }

    @Test
    void theRequestEventOfACallThatEndsOnALaterEventIsNotACall() {
        SpanEventBo request = newSpanEvent(20, 300,
                annotation(AnnotationKey.GEN_AI_REQUEST_MODEL, "gpt-4o-mini"),
                annotation(AnnotationKey.GEN_AI_REQUEST_PARAMS, "stream=true"));

        assertThat(LlmCallCompletion.read(request)).isNull();
        assertThat(LlmCallCompletion.read(newSpanEvent(20, 300))).isNull();
        assertThat(LlmCallCompletion.read(newSpanEvent(20, 300,
                annotation(AnnotationKey.GEN_AI_PROVIDER_NAME, "")))).isNull();
    }

    @Test
    void durationsAndStatusAreNormalized() {
        // seconds rounded to the millisecond, negative times as 0, the status in upper case
        assertThat(LlmCallCompletion.read(newSpanEvent(0, 1,
                annotation(AnnotationKey.GEN_AI_PROVIDER_NAME, "openai"),
                annotation(AnnotationKey.GEN_AI_STATUS, "Completed"),
                annotation(AnnotationKey.GEN_AI_CLIENT_OPERATION_DURATION, 1.2345))))
                .satisfies(call -> {
                    assertThat(call.elapsed()).isEqualTo(1235);
                    assertThat(call.status()).isEqualTo("COMPLETED");
                });
        assertThat(LlmCallCompletion.read(newSpanEvent(10, 1,
                annotation(AnnotationKey.GEN_AI_PROVIDER_NAME, "openai"),
                annotation(AnnotationKey.GEN_AI_CLIENT_OPERATION_DURATION, -1.0))))
                .satisfies(call -> {
                    assertThat(call.elapsed()).isZero();
                    assertThat(call.startTime(BASE_TIME)).isEqualTo(BASE_TIME + 10);
                });
        assertThat(LlmCallCompletion.read(newSpanEvent(10, -5,
                annotation(AnnotationKey.GEN_AI_PROVIDER_NAME, "openai"))).elapsed()).isZero();
        // a duration that is not a number is absent: the event spans the call
        assertThat(LlmCallCompletion.read(newSpanEvent(10, 40,
                annotation(AnnotationKey.GEN_AI_PROVIDER_NAME, "openai"),
                annotation(AnnotationKey.GEN_AI_CLIENT_OPERATION_DURATION, "1.5"))).elapsed()).isEqualTo(40);
    }

    @Test
    void nodeServiceType() {
        ServiceType unpaired = ServiceTypeFactory.of(3901, "UNPAIRED_INTERNAL", "UNPAIRED");
        ServiceTypeRegistryService registry = mock(ServiceTypeRegistryService.class);
        when(registry.findDesc("OPENAI")).thenReturn(List.of(OPENAI));

        // the request type of a completion event, the type itself otherwise
        assertThat(LlmCallCompletion.nodeServiceType(OPENAI_INTERNAL, registry)).isSameAs(OPENAI);
        assertThat(LlmCallCompletion.nodeServiceType(OPENAI, registry)).isSameAs(OPENAI);
        assertThat(LlmCallCompletion.nodeServiceType(unpaired, registry)).isSameAs(unpaired);
    }

    private static SpanEventBo newSpanEvent(int startElapsed, int endElapsed, AnnotationBo... annotations) {
        SpanEventBo spanEvent = new SpanEventBo();
        spanEvent.setStartElapsed(startElapsed);
        spanEvent.setEndElapsed(endElapsed);
        for (AnnotationBo annotation : annotations) {
            spanEvent.addAnnotation(annotation);
        }
        return spanEvent;
    }

    private static AnnotationBo annotation(AnnotationKey key, Object value) {
        return AnnotationBo.of(key.getCode(), value);
    }
}
