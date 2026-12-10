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

package com.navercorp.pinpoint.plugin.spring.ai;

/**
 * Field added to the {@code *Api} classes of Spring AI: the base URL that their constructor took, which they keep only
 * inside their RestClient and WebClient.
 */
public interface SpringAiBaseUrlAccessor {
    void _$PINPOINT$_setSpringAiBaseUrl(String baseUrl);

    String _$PINPOINT$_getSpringAiBaseUrl();
}
