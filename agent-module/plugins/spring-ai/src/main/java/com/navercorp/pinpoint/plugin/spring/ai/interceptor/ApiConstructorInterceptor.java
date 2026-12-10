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

package com.navercorp.pinpoint.plugin.spring.ai.interceptor;

import com.navercorp.pinpoint.bootstrap.interceptor.AroundInterceptor;
import com.navercorp.pinpoint.plugin.spring.ai.SpringAiBaseUrlAccessor;

/**
 * The constructors of the {@code *Api} classes of Spring AI (OllamaApi, MistralAiApi, DeepSeekApi), whose first
 * argument is the base URL: kept on the instance for the destination of the chat model that sends with it. A
 * constructor that takes built clients has no base URL: its first argument is a path, which has no host and gives no
 * destination.
 */
public class ApiConstructorInterceptor implements AroundInterceptor {

    @Override
    public void before(Object target, Object[] args) {
    }

    @Override
    public void after(Object target, Object[] args, Object result, Throwable throwable) {
        if (throwable == null && target instanceof SpringAiBaseUrlAccessor && args != null && args.length > 0 && args[0] instanceof String) {
            ((SpringAiBaseUrlAccessor) target)._$PINPOINT$_setSpringAiBaseUrl((String) args[0]);
        }
    }
}
