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
package org.apache.tomee.catalina.cdi;

import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ValveBase;
import org.apache.openejb.cdi.WebappWebBeansContext;
import org.apache.webbeans.config.WebBeansContext;
import org.apache.webbeans.web.context.WebContextsService;

import jakarta.servlet.ServletException;
import java.io.IOException;

/**
 * Request scope support for asynchronous requests: an asynchronous dispatch,
 * for which Tomcat calls no request listener, runs in the request scope of
 * its request.
 */
public class AsyncRequestContextsValve extends ValveBase {
    private final WebContextsService contextsService;
    private final WebContextsService parentContextsService;

    public AsyncRequestContextsValve(final WebBeansContext webBeansContext) {
        super(true);
        this.contextsService = (WebContextsService) webBeansContext.getContextsService();
        this.parentContextsService = webBeansContext instanceof WebappWebBeansContext
                ? (WebContextsService) ((WebappWebBeansContext) webBeansContext).getParent().getContextsService()
                : null;
    }

    @Override
    public void invoke(final Request request, final Response response) throws IOException, ServletException {
        final boolean asyncDispatch = request.isAsync();
        if (asyncDispatch) {
            if (parentContextsService != null) {
                parentContextsService.associateRequest(request);
            }
            contextsService.associateRequest(request);
        }

        try {
            getNext().invoke(request, response);
        } finally {
            if (asyncDispatch || request.isAsync()) {
                contextsService.removeThreadLocals();
                if (parentContextsService != null) {
                    parentContextsService.removeThreadLocals();
                }
            }
        }
    }
}
