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

package com.navercorp.pinpoint.plugin.jdk.httpclient;

/**
 * Marks a MultiExchange started inside the client destination scope of its caller, e.g. an LLM call of Spring AI. The
 * exchange sends its request on another thread, which does not see the scope of the caller's trace.
 */
public interface ClientDestinationScopeAccessor {
    void _$PINPOINT$_setClientDestinationScope(boolean clientDestinationScope);

    boolean _$PINPOINT$_getClientDestinationScope();
}
