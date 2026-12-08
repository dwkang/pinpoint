/*
 * Copyright 2018 NAVER Corp.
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

package com.navercorp.pinpoint.profiler.context;

import com.navercorp.pinpoint.bootstrap.context.AsyncContext;
import com.navercorp.pinpoint.bootstrap.context.AsyncState;
import com.navercorp.pinpoint.bootstrap.context.SpanEventRecorder;
import com.navercorp.pinpoint.bootstrap.context.Trace;
import com.navercorp.pinpoint.bootstrap.context.TraceBlock;
import com.navercorp.pinpoint.bootstrap.util.ScopeUtils;
import com.navercorp.pinpoint.common.trace.ServiceType;
import com.navercorp.pinpoint.profiler.context.id.TraceRoot;
import org.jspecify.annotations.Nullable;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * @author Woonduk Kang(emeroad)
 */
public class DefaultAsyncContext implements AsyncContext {


    private static final Logger logger = LogManager.getLogger(DefaultAsyncContext.class);

    private final TraceRoot traceRoot;
    private final AsyncId asyncId;

    private final AsyncContexts.Remote remote;

    @Nullable
    private final AsyncState asyncState;

    DefaultAsyncContext(AsyncContexts.Remote remote,
                        TraceRoot traceRoot,
                        AsyncId asyncId,
                        @Nullable AsyncState asyncState) {
        this.remote = Objects.requireNonNull(remote, "remote");

        this.traceRoot = Objects.requireNonNull(traceRoot, "traceRoot");
        this.asyncId = Objects.requireNonNull(asyncId, "asyncId");
        this.asyncState = asyncState;
    }


    public TraceRoot getTraceRoot() {
        return traceRoot;
    }

    public Trace continueAsyncTraceObject() {
        return continueAsyncTraceObject(true);
    }

    @Override
    public Trace continueAsyncTraceObject(boolean asyncTraceBlock) {
        final Reference<Trace> reference = remote.binder().get();
        final Trace nestedTrace = reference.get();
        if (nestedTrace != null) {
            // return Nested Trace Object?
            if (nestedTrace.canSampled()) {
                if (logger.isDebugEnabled()) {
                    logger.debug("asyncTraceContext.continuAsyncTraceObject() nestedTrace:{}", nestedTrace);
                }
                return nestedTrace;
            }
            return null;
        }

        return newAsyncContextTrace(reference, asyncTraceBlock);
    }

    private Trace newAsyncContextTrace(Reference<Trace> reference, boolean asyncTraceBlock) {
        final Trace asyncTrace = createAsyncTrace(asyncTraceBlock);
        bind(reference, asyncTrace);
        return initializeAsyncTrace(asyncTrace, asyncTraceBlock);
    }

    private Trace createAsyncTrace(boolean asyncTraceBlock) {
        return remote.asyncTraceContext().continueAsyncContextTraceObject(traceRoot, asyncId.nextLocalAsyncId(), asyncTraceBlock);
    }

    private Trace initializeAsyncTrace(Trace asyncTrace, boolean asyncTraceBlock) {
        if (logger.isDebugEnabled()) {
            logger.debug("asyncTraceContext.continuAsyncTraceObject(e) AsyncTrace:{}", asyncTrace);
        }

        if (AsyncScopeUtils.nested(asyncTrace, ASYNC_TRACE_SCOPE)) {
            return null;
        }

        if (asyncTraceBlock) {
            // first block.
            final SpanEventRecorder recorder = asyncTrace.currentSpanEventRecorder();
            if (recorder != null) {
                recorder.recordServiceType(ServiceType.ASYNC);
                recorder.recordApiId(remote.asyncMethodApiId());
            }
        }

        return asyncTrace;
    }

    @Override
    public void recordSpanEvent(Consumer<SpanEventRecorder> callback) {
        final Binder<Trace> binder = remote.binder();
        final Reference<Trace> reference = binder.get();
        final Trace previous = reference.get();
        if (previous != null && previous.canSampled() && !previous.isClosed()
                && previous.getId() == traceRoot.getLocalTransactionId()) {
            recordSpanEvent(previous, callback);
            return;
        }

        final Trace child = createAsyncTrace(true);
        reference.set(child);
        try {
            if (initializeAsyncTrace(child, true) != null) {
                recordSpanEvent(child, callback);
            }
        } finally {
            try {
                child.close();
            } finally {
                if (previous == null) {
                    binder.remove();
                } else {
                    binder.get().set(previous);
                }
            }
        }
    }

    private void recordSpanEvent(Trace trace, Consumer<SpanEventRecorder> callback) {
        ScopeUtils.entryAsyncTraceScope(trace);
        try (TraceBlock block = trace.getTraceBlock(this)) {
            block.begin();
            callback.accept(block);
        } finally {
            ScopeUtils.leaveAsyncTraceScope(trace);
        }
    }

    @Override
    public Trace continueAsyncTraceObject(Trace reuse) {
        if (reuse == null) {
            return continueAsyncTraceObject(false);
        }
        final Reference<Trace> reference = remote.binder().get();
        final Trace nestedTrace = reference.get();
        if (nestedTrace != null) {
            // same nesting semantics as continueAsyncTraceObject(boolean)
            if (nestedTrace.canSampled()) {
                return nestedTrace;
            }
            return null;
        }
        // rebind the caller's previously-created trace: no new LocalAsyncId, ChildTrace,
        // recorders or scope registration - just the thread binding.
        reference.set(reuse);
        return reuse;
    }

    private void bind(Reference<Trace> reference, Trace asyncTrace) {
        if (reference.get() != null) {
            throw new IllegalStateException("traceReference is null");
        }

        reference.set(asyncTrace);
    }


    @Override
    public Trace currentAsyncTraceObject() {
        final Reference<Trace> reference = remote.binder().get();
        final Trace trace = reference.get();
        if (trace == null) {
            return null;
        }
        if (trace.canSampled()) {
            return trace;
        }
        return null;
    }


    @Override
    public void close() {
        remote.binder().remove();
    }

    @Override
    public boolean finish() {
        final AsyncState copy = this.asyncState;
        if (copy != null) {
            copy.finish();
            return true;
        }
        return false;
    }

    @Nullable
    public AsyncState getAsyncState() {
        return asyncState;
    }

    @Override
    public String toString() {
        return "DefaultAsyncContext{" +
                "asyncId=" + asyncId +
                ", traceRoot=" + traceRoot +
                ", asyncState=" + asyncState +
                '}';
    }
}
