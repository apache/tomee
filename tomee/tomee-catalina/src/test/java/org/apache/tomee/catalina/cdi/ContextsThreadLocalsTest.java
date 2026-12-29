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

import org.apache.catalina.ThreadBindingListener;
import org.apache.openejb.cdi.CdiAppContextsService;
import org.apache.openejb.cdi.WebappWebBeansContext;
import org.apache.tomee.catalina.BeginWebBeansListener;
import org.apache.tomee.catalina.EEFilter;
import org.apache.webbeans.config.OpenWebBeansConfiguration;
import org.apache.webbeans.config.WebBeansContext;
import org.apache.webbeans.web.lifecycle.test.MockHttpSession;
import org.junit.After;
import org.junit.Test;

import jakarta.enterprise.context.RequestScoped;
import jakarta.enterprise.context.SessionScoped;
import jakarta.servlet.AsyncContext;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Properties;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

/**
 * The thread locals of the contexts service once a thread is done with a request.
 */
public class ContextsThreadLocalsTest {
    private static final ThreadBindingListener NO_OP = new ThreadBindingListener() {
        @Override
        public void bind() {
            // no-op
        }

        @Override
        public void unbind() {
            // no-op
        }
    };

    private final WebBeansContext application = webBeansContext(null);
    private final WebBeansContext webapp = webBeansContext(application);

    @After
    public void removeThreadLocals() {
        contexts(webapp).removeThreadLocals();
        contexts(application).removeThreadLocals();
    }

    @Test
    public void unbind() {
        final WebBeansThreadBindingListener listener = new WebBeansThreadBindingListener(webapp, NO_OP);
        listener.bind();
        startRequestAndSession(webapp);
        startRequestAndSession(application);

        listener.unbind();

        assertNoContexts(webapp);
        assertNoContexts(application);
    }

    @Test
    public void nestedUnbind() {
        final WebBeansThreadBindingListener listener = new WebBeansThreadBindingListener(webapp, NO_OP);
        startRequestAndSession(webapp);

        listener.bind();
        listener.unbind();

        assertNotNull(contexts(webapp).getRequestContext(false));
        assertNotNull(contexts(webapp).getSessionContext(false));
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

    /**
     * Completes a request of another web application of the same EAR, the parent is in use by the running request.
     */
    @Test
    public void completeInRequestOfOtherWebapp() {
        startRequestAndSession(application);
        final Object request = contexts(application).getRequestContext(false);
        final Object session = contexts(application).getSessionContext(false);
        final AsyncContext asyncContext = (AsyncContext) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{AsyncContext.class}, (proxy, method, args) -> null);

        new EEFilter.AsynContextWrapper(asyncContext, null, null, webapp).complete();

        assertSame(request, contexts(application).getRequestContext(false));
        assertSame(session, contexts(application).getSessionContext(false));
        assertNoContexts(webapp);
    }

    /**
     * The nested binding belongs to another web application of the same EAR than the running request.
     */
    @Test
    public void nestedUnbindOfOtherWebapp() {
        final WebBeansThreadBindingListener listener = new WebBeansThreadBindingListener(webapp, NO_OP);
        startRequestAndSession(application);
        final Object request = contexts(application).getRequestContext(false);

        listener.bind();
        contexts(webapp).startContext(SessionScoped.class, new MockHttpSession());
        listener.unbind();

        assertSame(request, contexts(application).getRequestContext(false));
        assertNoContexts(webapp);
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

    private static WebBeansContext webBeansContext(final WebBeansContext parent) {
        final Properties properties = new Properties();
        properties.setProperty(OpenWebBeansConfiguration.CONTEXTS_SERVICE, CdiAppContextsService.class.getName());
        return parent == null
                ? new WebBeansContext(new HashMap<>(), properties)
                : new WebappWebBeansContext(new HashMap<>(), properties, parent);
    }
}
