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
import com.navercorp.pinpoint.common.profiler.trace.TraceMetadataRegistrar;
import com.navercorp.pinpoint.common.trace.AnnotationKeyFactory;
import com.navercorp.pinpoint.common.trace.AnnotationKeyLocator;
import com.navercorp.pinpoint.common.trace.ServiceTypeFactory;
import com.navercorp.pinpoint.common.trace.ServiceTypeLocator;
import kotlin.jvm.functions.Function1;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The event that completes a stream or an async call records the end point and the destination of its request event.
 */
public class AnthropicCallTest {
    private static final URI GATEWAY = URI.create("https://llm-gateway.example.com:8443/anthropic");
    private static final URI ANTHROPIC = URI.create("https://api.anthropic.com");

    @BeforeAll
    public static void registerTraceMetadata() {
        // AnthropicConstants reads its service types and annotation keys from these registries (type-provider.yml)
        final ServiceTypeLocator serviceTypes = mock(ServiceTypeLocator.class);
        when(serviceTypes.findServiceTypeByName("ANTHROPIC")).thenReturn(ServiceTypeFactory.of(3200, "ANTHROPIC"));
        when(serviceTypes.findServiceTypeByName("ANTHROPIC_INTERNAL")).thenReturn(ServiceTypeFactory.of(3201, "ANTHROPIC_INTERNAL", "ANTHROPIC"));
        TraceMetadataRegistrar.registerServiceTypes(serviceTypes);
        final AnnotationKeyLocator annotationKeys = mock(AnnotationKeyLocator.class);
        when(annotationKeys.findAnnotationKey(430)).thenReturn(AnnotationKeyFactory.of(430, "anthropic.response.tool_use"));
        when(annotationKeys.findAnnotationKey(431)).thenReturn(AnnotationKeyFactory.of(431, "anthropic.stream.events"));
        TraceMetadataRegistrar.registerAnnotationKeys(annotationKeys);
    }

    @Test
    public void asyncCompletionEvent() {
        final AsyncMessageCallback callback = new AsyncMessageCallback(null, System.nanoTime(), false,
                new AnthropicCall("claude-sonnet-5-5", GATEWAY, false));
        callback.accept(null, null);
        final SpanEventRecorder recorder = mock(SpanEventRecorder.class);

        callback.record(recorder);

        verify(recorder).recordServiceType(AnthropicConstants.ANTHROPIC_INTERNAL);
        verify(recorder).recordEndPoint("llm-gateway.example.com:8443");
        verify(recorder).recordDestinationId("llm-gateway.example.com");
    }

    @Test
    public void streamCompletionEvent() {
        final AnthropicStreamState state = new AnthropicStreamState(null, System.nanoTime(), false,
                new AnthropicCall("claude-haiku-5-5", ANTHROPIC, true));
        state.onClose();
        final SpanEventRecorder recorder = mock(SpanEventRecorder.class);

        state.record(recorder);

        verify(recorder).recordServiceType(AnthropicConstants.ANTHROPIC_INTERNAL);
        verify(recorder).recordEndPoint("api.anthropic.com");
        verify(recorder).recordDestinationId("api.anthropic.com");
    }

    @Test
    public void unknownBaseUrl() {
        final SpanEventRecorder recorder = mock(SpanEventRecorder.class);

        new AnthropicCall("claude-haiku-5-5", null, false).record(recorder, AnthropicConstants.STATUS_COMPLETED, null);

        verify(recorder, never()).recordEndPoint(any());
        verify(recorder, never()).recordDestinationId(any());
    }

    @Test
    public void asyncFailureEvent() {
        final IllegalStateException failure = new IllegalStateException("boom");
        final AsyncMessageCallback callback = new AsyncMessageCallback(null, System.nanoTime(), true,
                new AnthropicCall("claude-sonnet-5-5", ANTHROPIC, false));
        // a dependent stage reports the failure of the call wrapped in a CompletionException
        callback.accept(null, new CompletionException(failure));
        final SpanEventRecorder recorder = mock(SpanEventRecorder.class);

        callback.record(recorder);

        verify(recorder).recordAttribute(AnthropicConstants.STATUS, AnthropicConstants.STATUS_ERROR);
        verify(recorder).recordAttribute(AnthropicConstants.ERROR_TYPE, IllegalStateException.class.getName());
        verify(recorder).recordException(true, failure);
    }

    /**
     * The agent fails while it records the completion of a stream whose event the SDK could not map: the
     * application still gets the SDK's exception.
     */
    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    public void transformFailureIsRethrownUnchanged() {
        final AsyncContext asyncContext = mock(AsyncContext.class);
        final Trace trace = mock(Trace.class);
        when(asyncContext.continueAsyncTraceObject(true)).thenReturn(trace);
        when(trace.getTraceBlock(asyncContext)).thenThrow(new IllegalStateException("agent"));
        final AnthropicStreamState state = new AnthropicStreamState(asyncContext, System.nanoTime(), false,
                new AnthropicCall("claude-haiku-5-5", ANTHROPIC, true));
        final RuntimeException sdkFailure = new RuntimeException("invalid event");
        final Function1 failing = input -> {
            throw sdkFailure;
        };
        final EventObservingTransform transform = new EventObservingTransform(failing, state);

        assertSame(sdkFailure, assertThrows(RuntimeException.class, () -> transform.invoke("event")));
        assertTrue(state.isCompleted());
    }

    @Test
    public void toSeconds() {
        // seconds to the millisecond: the server reads gen_ai.client.operation.duration back in milliseconds
        assertEquals(1.234d, AnthropicAttributes.toSeconds(1_234_567_890L));
        assertEquals(0d, AnthropicAttributes.toSeconds(-5L));
    }
}
