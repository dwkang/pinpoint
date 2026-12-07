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

import com.navercorp.pinpoint.bootstrap.context.SpanEventRecorder;
import com.navercorp.pinpoint.common.profiler.trace.TraceMetadataRegistrar;
import com.navercorp.pinpoint.common.trace.AnnotationKeyFactory;
import com.navercorp.pinpoint.common.trace.AnnotationKeyLocator;
import com.navercorp.pinpoint.common.trace.ServiceTypeFactory;
import com.navercorp.pinpoint.common.trace.ServiceTypeLocator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.URI;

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
}
