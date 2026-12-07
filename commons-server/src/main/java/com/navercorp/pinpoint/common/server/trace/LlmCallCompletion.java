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
import com.navercorp.pinpoint.common.server.bo.SpanEventBo;
import com.navercorp.pinpoint.common.trace.AnnotationKey;
import com.navercorp.pinpoint.common.trace.ServiceType;
import com.navercorp.pinpoint.loader.service.ServiceTypeRegistryService;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Locale;

/**
 * The end of an LLM call, read from the span event that an LLM SDK plugin records the call on: the gen_ai.* keys of
 * commons {@link AnnotationKey}. The server map links and the LLM statistics read a call with this one rule, so both
 * count a call once, with the same elapsed time and status.
 * <p>
 * The event that completes a call is the request event of a synchronous call (or of a call that failed, or of a stream
 * that is not observed), or the event recorded when a stream or an asynchronous call ends. It carries
 * gen_ai.provider.name, which a plugin records once per call; the request event of a stream or of an asynchronous call
 * does not, so a call is read once.
 * <p>
 * A call that ends after its request event is recorded on an event that starts when the call ends and carries
 * gen_ai.client.operation.duration: the call starts that long before the event. Otherwise the event spans the call.
 */
public final class LlmCallCompletion {
    public static final String STATUS_ERROR = "ERROR";
    public static final String STATUS_UNKNOWN = "UNKNOWN";
    /**
     * The node name of an LLM call without a destination id, like UNKNOWN_DATABASE of a database call.
     */
    public static final String UNKNOWN_DESTINATION = "UNKNOWN_LLM";

    private static final int PROVIDER_NAME = AnnotationKey.GEN_AI_PROVIDER_NAME.getCode();
    private static final int CLIENT_OPERATION_DURATION = AnnotationKey.GEN_AI_CLIENT_OPERATION_DURATION.getCode();
    private static final int STATUS = AnnotationKey.GEN_AI_STATUS.getCode();

    private static final long ABSENT = -1L;

    private final String provider;
    private final int startElapsed;
    /**
     * {@link #ABSENT} when the event spans the call
     */
    private final long duration;
    private final long elapsed;
    private final String status;

    private LlmCallCompletion(String provider, int startElapsed, long duration, long elapsed, String status) {
        this.provider = provider;
        this.startElapsed = startElapsed;
        this.duration = duration;
        this.elapsed = elapsed;
        this.status = status;
    }

    /**
     * @return null when the span event does not complete an LLM call (it has no gen_ai.provider.name)
     */
    public static @Nullable LlmCallCompletion read(SpanEventBo spanEvent) {
        final List<AnnotationBo> annotations = spanEvent.getAnnotationBoList();
        if (annotations == null || annotations.isEmpty()) {
            return null;
        }
        String provider = null;
        long duration = ABSENT;
        String status = null;
        for (AnnotationBo annotation : annotations) {
            final int key = annotation.getKey();
            if (key == PROVIDER_NAME) {
                provider = string(annotation.getValue());
            } else if (key == CLIENT_OPERATION_DURATION) {
                duration = secondsToMillis(annotation.getValue());
            } else if (key == STATUS) {
                status = string(annotation.getValue());
            }
        }
        if (provider == null) {
            return null;
        }
        // recorded when the call ended, after its request event, or else on the event that spans the call
        final long elapsed = duration != ABSENT ? duration : Math.max(0, spanEvent.getEndElapsed());
        return new LlmCallCompletion(provider, spanEvent.getStartElapsed(), duration, elapsed,
                status(status, spanEvent.hasException()));
    }

    /**
     * The service type of the node that an LLM call is recorded on: the type of a request event, and the request type
     * of a completion event ({@code OPENAI} for {@code OPENAI_INTERNAL}, whose desc is {@code OPENAI}). The desc lookup
     * holds only the RECORD_STATISTICS and ALIAS types.
     *
     * @return the type itself when its desc has no RECORD_STATISTICS type
     */
    public static ServiceType nodeServiceType(ServiceType serviceType, ServiceTypeRegistryService registry) {
        if (serviceType.isRecordStatistics()) {
            return serviceType;
        }
        final List<ServiceType> descTypes = registry.findDesc(serviceType.getDesc());
        if (descTypes != null) {
            for (ServiceType descType : descTypes) {
                if (descType.isRecordStatistics()) {
                    return descType;
                }
            }
        }
        return serviceType;
    }

    /**
     * gen_ai.provider.name
     */
    public String provider() {
        return provider;
    }

    /**
     * @return milliseconds, from the start of the call to the end of its response
     */
    public long elapsed() {
        return elapsed;
    }

    /**
     * @param baseTime the start time of the span or span chunk, which the span event's start is relative to
     * @return the time the call started
     */
    public long startTime(long baseTime) {
        final long eventStart = baseTime + startElapsed;
        if (duration != ABSENT) {
            return eventStart - duration;
        }
        return eventStart;
    }

    /**
     * gen_ai.status ({@code completed}, {@code error}, {@code closed}) in upper case. Without one, a call with an
     * exception failed ({@link #STATUS_ERROR}), and the end of any other was not observed ({@link #STATUS_UNKNOWN}).
     */
    public String status() {
        return status;
    }

    public boolean isError() {
        return STATUS_ERROR.equals(status);
    }

    private static String status(@Nullable String status, boolean hasException) {
        if (status != null) {
            return status.toUpperCase(Locale.ROOT);
        }
        return hasException ? STATUS_ERROR : STATUS_UNKNOWN;
    }

    private static @Nullable String string(@Nullable Object value) {
        if (value instanceof String string && !string.isEmpty()) {
            return string;
        }
        return null;
    }

    /**
     * @param value seconds, as gen_ai.* durations are
     */
    private static long secondsToMillis(@Nullable Object value) {
        if (value instanceof Number number) {
            return Math.max(0L, Math.round(number.doubleValue() * 1000d));
        }
        return ABSENT;
    }

    @Override
    public String toString() {
        return "LlmCallCompletion{" +
                "provider='" + provider + '\'' +
                ", elapsed=" + elapsed +
                ", status='" + status + '\'' +
                '}';
    }
}
