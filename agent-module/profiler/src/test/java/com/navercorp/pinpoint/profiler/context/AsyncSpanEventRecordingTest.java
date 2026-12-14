/*
 * Copyright 2026 NAVER Corp.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.navercorp.pinpoint.profiler.context;

import com.navercorp.pinpoint.bootstrap.context.AsyncContext;
import com.navercorp.pinpoint.bootstrap.context.Trace;
import com.navercorp.pinpoint.bootstrap.context.TraceBlock;
import com.navercorp.pinpoint.profiler.context.id.TraceRoot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AsyncSpanEventRecordingTest {
    private final Binder<Trace> binder = new ThreadLocalBinder<>();
    private final TraceRoot root = mock(TraceRoot.class);
    private final AsyncTraceContext factory = mock(AsyncTraceContext.class);
    private final AsyncId asyncId = mock(AsyncId.class);
    private final AsyncContext context = AsyncContexts.remote(factory, binder, 0).sync(root, asyncId);
    private final Trace child = mock(Trace.class);
    private final TraceBlock childBlock = mock(TraceBlock.class);

    @BeforeEach
    void setUp() {
        LocalAsyncId localId = new DefaultLocalAsyncId(3, 0);
        when(root.getLocalTransactionId()).thenReturn(10L);
        when(asyncId.nextLocalAsyncId()).thenReturn(localId);
        when(factory.continueAsyncContextTraceObject(root, localId, true)).thenReturn(child);
        when(child.getTraceBlock(context)).thenReturn(childBlock);
    }

    @Test
    void recordsInlineWhenTheCallerStillOwnsTheThread() {
        Trace owner = mock(Trace.class);
        TraceBlock ownerBlock = mock(TraceBlock.class);
        when(owner.canSampled()).thenReturn(true);
        when(owner.getId()).thenReturn(10L);
        when(owner.getTraceBlock(context)).thenReturn(ownerBlock);
        binder.get().set(owner);

        context.recordSpanEvent(recorder -> assertThat(recorder).isSameAs(ownerBlock));

        verify(ownerBlock).begin();
        verify(ownerBlock).close();
        verify(owner, never()).close();
        verifyNoInteractions(factory);
        assertThat(binder.get().get()).isSameAs(owner);
    }

    @Test
    void restoresASampledRequestOnTheCallbackThread() {
        assertOtherRequestRestored(true);
    }

    @Test
    void restoresAnUnsampledRequestOnTheCallbackThread() {
        assertOtherRequestRestored(false);
    }

    private void assertOtherRequestRestored(boolean sampled) {
        Trace other = mock(Trace.class);
        when(other.canSampled()).thenReturn(sampled);
        when(other.getId()).thenReturn(20L);
        binder.get().set(other);

        context.recordSpanEvent(recorder -> {
            assertThat(binder.get().get()).isSameAs(child);
            assertThat(recorder).isSameAs(childBlock);
        });

        verify(childBlock).begin();
        verify(childBlock).close();
        verify(child).close();
        verify(other, never()).close();
        assertThat(binder.get().get()).isSameAs(other);
    }

    @Test
    void restoresTheThreadEvenIfRecordingFails() {
        Trace other = mock(Trace.class);
        binder.get().set(other);
        IllegalStateException failure = new IllegalStateException();

        assertThatThrownBy(() -> context.recordSpanEvent(recorder -> {
            throw failure;
        })).isSameAs(failure);

        verify(childBlock).close();
        verify(child).close();
        assertThat(binder.get().get()).isSameAs(other);
    }

    @Test
    void releasesTheChildOnAnUnboundThread() {
        context.recordSpanEvent(recorder -> assertThat(recorder).isSameAs(childBlock));

        verify(child).close();
        assertThat(binder.get().get()).isNull();
    }
}
