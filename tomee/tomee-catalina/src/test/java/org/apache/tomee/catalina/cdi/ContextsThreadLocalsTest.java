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
import org.apache.openejb.cdi.CdiAppContextsService;
import org.apache.openejb.cdi.WebappWebBeansContext;
import org.apache.tomee.catalina.BeginWebBeansListener;
import org.apache.tomee.catalina.EEFilter;
import org.apache.tomee.catalina.EndWebBeansListener;
import org.apache.webbeans.config.OpenWebBeansConfiguration;
import org.apache.webbeans.config.WebBeansContext;
import org.apache.webbeans.web.lifecycle.test.MockHttpSession;
import org.junit.After;
import org.junit.Test;

import jakarta.enterprise.context.RequestScoped;
import jakarta.enterprise.context.SessionScoped;
import jakarta.enterprise.context.spi.Context;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletRequestEvent;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * The thread locals of the contexts service once a thread is done with a request.
 */
public class ContextsThreadLocalsTest {
    private final WebBeansContext application = webBeansContext(null);
    private final WebBeansContext webapp = webBeansContext(application);

    @After
    public void removeThreadLocals() {
        contexts(webapp).removeThreadLocals();
        contexts(application).removeThreadLocals();
    }

    /**
     * An asynchronous request keeps its contexts until it is completed.
     */
    @Test
    public void asyncRequest() throws Exception {
        final TestRequest request = new TestRequest();
        final ServletRequestEvent event = event(request);
        final BeginWebBeansListener listener = new BeginWebBeansListener(webapp);
        listener.requestInitialized(event);
        startRequestAndSession(webapp);
        startRequestAndSession(application);
        final Context requestContext = contexts(webapp).getRequestContext(false);
        final Context applicationRequestContext = contexts(application).getRequestContext(false);

        final AtomicInteger released = new AtomicInteger();
        CdiAppContextsService.pushRequestReleasable(released::incrementAndGet);

        invoke(request, () -> request.async = true);

        assertNoContexts(webapp);
        assertNoContexts(application);
        assertTrue(requestContext.isActive());
        assertTrue(applicationRequestContext.isActive());
        assertEquals(1, released.get());

        // an asynchronous dispatch
        invoke(request, () -> {
            assertSame(requestContext, contexts(webapp).getRequestContext(false));
            assertSame(applicationRequestContext, contexts(application).getRequestContext(false));
            assertNotNull(contexts(webapp).getSessionContext(false));
            request.async = false;
        });

        assertNoContexts(webapp);
        assertNoContexts(application);
        assertTrue(requestContext.isActive());

        new EndWebBeansListener(webapp).requestDestroyed(event);

        assertSame(requestContext, contexts(webapp).getRequestContext(false));
        assertSame(applicationRequestContext, contexts(application).getRequestContext(false));

        listener.requestDestroyed(event);

        assertFalse(requestContext.isActive());
        assertFalse(applicationRequestContext.isActive());
        assertNoContexts(webapp);
        assertNoContexts(application);
    }

    @Test
    public void synchronousRequest() throws Exception {
        final TestRequest request = new TestRequest();
        final ServletRequestEvent event = event(request);
        final BeginWebBeansListener listener = new BeginWebBeansListener(webapp);
        listener.requestInitialized(event);
        startRequestAndSession(webapp);
        startRequestAndSession(application);

        invoke(request, () -> {
        });

        assertNotNull(contexts(webapp).getRequestContext(false));
        assertNotNull(contexts(webapp).getSessionContext(false));
        assertNotNull(contexts(application).getRequestContext(false));

        listener.requestDestroyed(event);

        assertNoContexts(webapp);
        assertNoContexts(application);
    }

    @Test
    public void requestDestroyed() {
        final BeginWebBeansListener listener = new BeginWebBeansListener(webapp);
        listener.requestInitialized(null);
        startRequestAndSession(webapp);
        startRequestAndSession(application);

        listener.requestDestroyed(null);

        assertNoContexts(webapp);
        assertNoContexts(application);
    }

    @Test
    public void asyncTask() {
        final AsyncContext asyncContext = (AsyncContext) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{AsyncContext.class}, (proxy, method, args) -> {
                    if ("start".equals(method.getName())) {
                        ((Runnable) args[0]).run();
                    }
                    return null;
                });

        new EEFilter.AsynContextWrapper(asyncContext, null, null, webapp).start(() -> {
            contexts(webapp).startContext(SessionScoped.class, new MockHttpSession());
            contexts(application).startContext(SessionScoped.class, new MockHttpSession());
        });

        assertNoContexts(webapp);
        assertNoContexts(application);
    }

    private void invoke(final TestRequest request, final Runnable servlet) throws Exception {
        final AsyncRequestContextsValve valve = new AsyncRequestContextsValve(webapp);
        valve.setNext(new ValveBase(true) {
            @Override
            public void invoke(final Request request, final Response response) {
                servlet.run();
            }
        });
        valve.invoke(request, null);
    }

    private static ServletRequestEvent event(final TestRequest request) {
        final ServletContext servletContext = (ServletContext) Proxy.newProxyInstance(
                ContextsThreadLocalsTest.class.getClassLoader(), new Class<?>[]{ServletContext.class}, (proxy, method, args) -> null);
        return new ServletRequestEvent(servletContext, request);
    }

    private static void startRequestAndSession(final WebBeansContext webBeansContext) {
        if (contexts(webBeansContext).getRequestContext(false) == null) {
            contexts(webBeansContext).startContext(RequestScoped.class, null);
        }
        contexts(webBeansContext).startContext(SessionScoped.class, new MockHttpSession());
    }

    private static void assertNoContexts(final WebBeansContext webBeansContext) {
        assertNull(contexts(webBeansContext).getRequestContext(false));
        assertNull(contexts(webBeansContext).getSessionContext(false));
    }

    private static CdiAppContextsService contexts(final WebBeansContext webBeansContext) {
        return (CdiAppContextsService) webBeansContext.getContextsService();
    }

    private static class TestRequest extends Request {
        private boolean async;

        private TestRequest() {
            super(null, new org.apache.coyote.Request());
        }

        @Override
        public boolean isAsync() {
            return async;
        }
    }

    private static WebBeansContext webBeansContext(final WebBeansContext parent) {
        final Properties properties = new Properties();
        properties.setProperty(OpenWebBeansConfiguration.CONTEXTS_SERVICE, CdiAppContextsService.class.getName());
        return parent == null
                ? new WebBeansContext(new HashMap<>(), properties)
                : new WebappWebBeansContext(new HashMap<>(), properties, parent);
    }
}
