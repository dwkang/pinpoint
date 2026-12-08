/*
 *  Copyright 2016 NAVER Corp.
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */

package com.navercorp.pinpoint.web.scatter.vo;

import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * @author Taejin Koo
 */
public class DotAgentInfo {

    private final String agentId;
    private final String transactionAgentId;
    private final long transactionAgentStartTime;
    private final @Nullable String serverAddress;

    public DotAgentInfo(Dot dot) {
        this(dot.getAgentId(), dot.getTransactionId().toString(), 0, dot.getServerAddress());
    }

    public DotAgentInfo(String agentId, String transactionAgentId, long transactionAgentStartTime) {
        this(agentId, transactionAgentId, transactionAgentStartTime, null);
    }

    private DotAgentInfo(String agentId, String transactionAgentId, long transactionAgentStartTime, @Nullable String serverAddress) {
        this.agentId = agentId;
        this.transactionAgentId = transactionAgentId;
        this.transactionAgentStartTime = transactionAgentStartTime;
        this.serverAddress = serverAddress;
    }

    public String getAgentId() {
        return agentId;
    }

    public String getTransactionAgentId() {
        return transactionAgentId;
    }

    public long getTransactionAgentStartTime() {
        return transactionAgentStartTime;
    }

    public @Nullable String getServerAddress() {
        return serverAddress;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }

        DotAgentInfo that = (DotAgentInfo) o;

        return transactionAgentStartTime == that.transactionAgentStartTime
                && Objects.equals(agentId, that.agentId)
                && Objects.equals(transactionAgentId, that.transactionAgentId)
                && Objects.equals(serverAddress, that.serverAddress);
    }

    @Override
    public int hashCode() {
        int result = agentId != null ? agentId.hashCode() : 0;
        result = 31 * result + (transactionAgentId != null ? transactionAgentId.hashCode() : 0);
        result = 31 * result + Long.hashCode(transactionAgentStartTime);
        return 31 * result + Objects.hashCode(serverAddress);
    }

}
