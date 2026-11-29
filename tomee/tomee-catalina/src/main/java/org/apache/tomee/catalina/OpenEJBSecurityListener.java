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
package org.apache.tomee.catalina;

import org.apache.catalina.Context;
import org.apache.catalina.LifecycleException;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ValveBase;

import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.ServletException;
import java.io.IOException;

public class OpenEJBSecurityListener implements AsyncListener {
    public static final ThreadLocal<Request> requests = new ThreadLocal<>();

    private TomcatSecurityService securityService;
    private Object oldState;
    private Request request;

    public OpenEJBSecurityListener(final TomcatSecurityService service, final Request req) {
        securityService = service;
        request = req;
    }

    @Override
    public void onComplete(final AsyncEvent asyncEvent) throws IOException {
        asyncExit();
    }

    @Override
    public void onError(final AsyncEvent asyncEvent) throws IOException {
        asyncExit();
    }

    @Override
    public void onStartAsync(final AsyncEvent asyncEvent) throws IOException {
        asyncEvent.getAsyncContext().addListener(this); // super vicious isn't it? that's in servlet spec, start != end events.
        requests.set(request);
        enter();
    }

    @Override
    public void onTimeout(final AsyncEvent asyncEvent) throws IOException {
        asyncExit();
    }

    private void asyncExit() {
        try {
            exit();
        } finally {
            try {
                requests.remove();
            } finally {
                TransactionCleanup.clean();
            }
        }
    }

    public void enter() {
        if (securityService != null && request.getWrapper() != null) {
            oldState = securityService.enterWebApp(request.getWrapper().getRealm(), request.getPrincipal(), request.getWrapper().getRunAs());
        }
    }

    public void exit() {
        if (securityService != null) {
            securityService.exitWebApp(oldState);
        }
    }

    public static class RequestCapturer extends ValveBase {
        public RequestCapturer() {
            super(true);
        }

        @Override
        protected synchronized void startInternal() throws LifecycleException {
            super.startInternal();
        }

        @Override
        public void invoke(final Request request, final Response response) throws IOException, ServletException {
            requests.set(request);
            try {
                getNext().invoke(request, response);
            } finally {
                try {
                    requests.remove();
                } finally {
                    // on the Host pipeline, so this wraps requestDestroyed and the error page
                    // handling in StandardHostValve too, see TransactionCleanup. StandardHostValve
                    // has unbound the webapp class loader by now, so bind it again for the
                    // afterCompletion callbacks a rollback runs
                    final Context context = request.getContext();
                    final ClassLoader old = context == null ? null : context.bind(null);
                    try {
                        TransactionCleanup.clean();
                    } finally {
                        if (context != null) {
                            context.unbind(old);
                        }
                    }
                }
            }
        }
    }
}
