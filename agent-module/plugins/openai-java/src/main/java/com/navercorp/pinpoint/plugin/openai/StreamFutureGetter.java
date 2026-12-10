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

import java.util.concurrent.CompletableFuture;

/**
 * Getter for the Kotlin-captured {@code $this_toAsync} field of {@code AsyncStreamResponseKt$toAsync$1}: the future of
 * the StreamResponse that the AsyncStreamResponse reads.
 */
@SuppressWarnings("rawtypes")
public interface StreamFutureGetter {
    CompletableFuture _$PINPOINT$_getOpenAiStreamFuture();
}
