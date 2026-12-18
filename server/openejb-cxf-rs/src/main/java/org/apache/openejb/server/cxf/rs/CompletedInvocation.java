/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.openejb.server.cxf.rs;

import org.apache.cxf.jaxrs.impl.AsyncResponseImpl;
import org.apache.cxf.jaxrs.model.OperationResourceInfo;
import org.apache.cxf.message.Exchange;

import jakarta.ws.rs.container.AsyncResponse;

/**
 * Marks on the exchange that the resource method of an operation returned normally, so its result is a return
 * value to validate. The result of a sub-resource locator never is. Responses produced without that, by a filter
 * calling {@code abortWith}, an exception thrown while the resource instance is created or validated, an exception
 * thrown by the method or an exceptionally completed asynchronous result, are not return values of the method.
 */
public final class CompletedInvocation {
    private final OperationResourceInfo operation;

    /**
     * @param exchange the exchange whose currently selected operation returned normally
     */
    public CompletedInvocation(final Exchange exchange) {
        this.operation = exchange.get(OperationResourceInfo.class);
    }

    /**
     * @return true when the response of the exchange is the result of the operation this invocation completed
     */
    public boolean isResultOf(final Exchange exchange) {
        // a locator returns the sub-resource, never the entity of the response. The exchange keeps the locator
        // when no sub-resource method matches or when that method fails.
        if (operation == null || operation.isSubResourceLocator() || operation != exchange.get(OperationResourceInfo.class)) {
            return false;
        }
        // an asynchronous result (AsyncResponse or CompletionStage) completed with an exception
        final AsyncResponse asyncResponse = exchange.get(AsyncResponse.class);
        return !(asyncResponse instanceof AsyncResponseImpl impl && impl.getResponseObject() instanceof Throwable);
    }
}
