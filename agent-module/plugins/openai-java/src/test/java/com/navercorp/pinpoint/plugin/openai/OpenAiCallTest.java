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
public class OpenAiCallTest {
    private static final URI AZURE = URI.create("https://my-resource.openai.azure.com:8443/openai/deployments/gpt-4o");
    private static final URI OPENAI = URI.create("https://api.openai.com/v1");

    @BeforeAll
    public static void registerTraceMetadata() {
        // OpenAiConstants reads its service types and annotation keys from these registries (type-provider.yml)
        final ServiceTypeLocator serviceTypes = mock(ServiceTypeLocator.class);
        when(serviceTypes.findServiceTypeByName("OPENAI")).thenReturn(ServiceTypeFactory.of(2820, "OPENAI"));
        when(serviceTypes.findServiceTypeByName("OPENAI_INTERNAL")).thenReturn(ServiceTypeFactory.of(2821, "OPENAI_INTERNAL", "OPENAI"));
        TraceMetadataRegistrar.registerServiceTypes(serviceTypes);
        final AnnotationKeyLocator annotationKeys = mock(AnnotationKeyLocator.class);
        when(annotationKeys.findAnnotationKey(958)).thenReturn(AnnotationKeyFactory.of(958, "openai.response.tool_calls"));
        when(annotationKeys.findAnnotationKey(961)).thenReturn(AnnotationKeyFactory.of(961, "openai.stream.chunks"));
        TraceMetadataRegistrar.registerAnnotationKeys(annotationKeys);
    }

    @Test
    public void asyncCompletionEvent() {
        final AsyncChatCompletionCallback callback = new AsyncChatCompletionCallback(null, System.nanoTime(), false,
                new OpenAiCall("gpt-4o", AZURE, false));
        callback.accept(null, null);
        final SpanEventRecorder recorder = mock(SpanEventRecorder.class);

        callback.record(recorder);

        verify(recorder).recordServiceType(OpenAiConstants.OPENAI_INTERNAL);
        verify(recorder).recordEndPoint("my-resource.openai.azure.com:8443");
        verify(recorder).recordDestinationId("my-resource.openai.azure.com");
    }

    @Test
    public void streamCompletionEvent() {
        final OpenAiStreamState state = new OpenAiStreamState(null, System.nanoTime(), true, 1, false,
                new OpenAiCall("gpt-4o-mini", OPENAI, true));
        state.onClose();
        final SpanEventRecorder recorder = mock(SpanEventRecorder.class);

        state.record(recorder);

        verify(recorder).recordServiceType(OpenAiConstants.OPENAI_INTERNAL);
        verify(recorder).recordEndPoint("api.openai.com");
        verify(recorder).recordDestinationId("api.openai.com");
    }

    @Test
    public void unknownBaseUrl() {
        final SpanEventRecorder recorder = mock(SpanEventRecorder.class);

        new OpenAiCall("gpt-4o-mini", null, false).record(recorder, OpenAiConstants.STATUS_COMPLETED, null);

        verify(recorder, never()).recordEndPoint(any());
        verify(recorder, never()).recordDestinationId(any());
    }
}
