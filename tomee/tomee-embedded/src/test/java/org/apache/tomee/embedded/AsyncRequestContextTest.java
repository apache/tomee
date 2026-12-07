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
package org.apache.tomee.embedded;

import org.apache.openejb.loader.Files;
import org.apache.openejb.util.NetworkUtil;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.asset.EmptyAsset;
import org.jboss.shrinkwrap.api.exporter.ZipExporter;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.RequestScoped;
import jakarta.enterprise.context.SessionScoped;
import jakarta.inject.Inject;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletRequestEvent;
import jakarta.servlet.ServletRequestListener;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.annotation.WebListener;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.File;
import java.io.IOException;
import java.io.Serializable;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;

/**
 * An asynchronous request keeps its request context until it is completed, whichever thread works
 * on it. The context is destroyed once, at the end of the request.
 */
public class AsyncRequestContextTest {
    private static Container container;

    @BeforeClass
    public static void start() throws Exception {
        final File war = new File(Files.mkdirs(new File("target/" + AsyncRequestContextTest.class.getSimpleName())), "async.war");
        ShrinkWrap.create(WebArchive.class, war.getName())
                .addClasses(Value.class, RequestValue.class, SessionValue.class, Values.class, Recorder.class,
                        AsyncServlet.class, TargetServlet.class, RecordedServlet.class, AfterChainFilter.class,
                        RequestListener.class)
                .addAsWebInfResource(EmptyAsset.INSTANCE, "beans.xml")
                .as(ZipExporter.class)
                .exportTo(war, true);

        container = new Container(new Configuration().http(NetworkUtil.getNextAvailablePort()));
        container.deploy("async", war);
    }

    @AfterClass
    public static void stop() throws Exception {
        if (container != null) {
            container.close();
        }
    }

    /**
     * A task of the asynchronous context works in the contexts of its request.
     */
    @Test
    public void task() throws Exception {
        assertEquals("request session", get(client(), "task"));
    }

    /**
     * The target of an asynchronous dispatch works in the contexts of the request, also when the
     * dispatch is processed by another thread than the one that started the asynchronous processing.
     */
    @Test
    public void dispatch() throws Exception {
        assertEquals("request session", get(client(), "dispatch"));
    }

    @Test
    public void dispatchFromTask() throws Exception {
        assertEquals("request session", get(client(), "dispatch-from-task"));
    }

    /**
     * The listeners are called at the end of the request, before its contexts are destroyed.
     */
    @Test
    public void listener() throws Exception {
        final HttpClient client = client();
        final int index = Integer.parseInt(get(client, "listener"));

        assertEquals("complete request session", awaitRecorded(client, index));
    }

    /**
     * The request listeners of the application are called before the contexts are destroyed, on the
     * thread that completes the request.
     */
    @Test
    public void requestListener() throws Exception {
        final HttpClient client = client();
        final int index = Integer.parseInt(get(client, "request-listener"));

        assertEquals("destroyed request session", awaitRecorded(client, index));
    }

    /**
     * A filter is still in the request once the servlet has started the asynchronous processing.
     */
    @Test
    public void filterAfterAsyncStart() throws Exception {
        assertEquals("request session", get(client(), "filter"));
    }

    /**
     * The request context is destroyed once, at the end of the request.
     */
    @Test
    public void destroyedOnce() throws Exception {
        final HttpClient client = client();
        final int before = Integer.parseInt(get(client, "destroyed"));

        assertEquals("request session", get(client, "task"));
        assertEquals("request session", get(client, "dispatch-from-task"));

        awaitDestroyed(client, before + 2);
        // a context destroyed by more than one of the threads would show up shortly after
        Thread.sleep(250);
        assertEquals(before + 2, Integer.parseInt(get(client, "destroyed")));
    }

    private static void awaitDestroyed(final HttpClient client, final int expected) throws Exception {
        final long end = System.nanoTime() + 10_000_000_000L;
        while (Integer.parseInt(get(client, "destroyed")) < expected && System.nanoTime() < end) {
            Thread.sleep(20);
        }
    }

    // the request ends after its response is sent
    private static String awaitRecorded(final HttpClient client, final int index) throws Exception {
        final long end = System.nanoTime() + 10_000_000_000L;
        String recorded = get(client, "recorded&index=" + index);
        while (recorded.isEmpty() && System.nanoTime() < end) {
            Thread.sleep(20);
            recorded = get(client, "recorded&index=" + index);
        }
        return recorded;
    }

    private static HttpClient client() {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .cookieHandler(new CookieManager())
                .build();
    }

    private static String get(final HttpClient client, final String mode) throws Exception {
        final String path = mode.startsWith("recorded") || mode.equals("destroyed") ? "/async/recorded?mode=" : "/async/async?mode=";
        final String url = "http://localhost:" + container.getConfiguration().getHttpPort() + path + mode;
        return client.send(HttpRequest.newBuilder(URI.create(url)).build(), BodyHandlers.ofString()).body();
    }

    public abstract static class Value implements Serializable {
        private String value;

        public String getValue() {
            return value;
        }

        public void setValue(final String value) {
            this.value = value;
        }
    }

    @RequestScoped
    public static class RequestValue extends Value {
        @Inject
        private Recorder recorder;

        @PreDestroy
        private void destroyed() {
            recorder.destroyed();
        }
    }

    @SessionScoped
    public static class SessionValue extends Value {
    }

    @ApplicationScoped
    public static class Recorder {
        private final List<String> recorded = new CopyOnWriteArrayList<>();
        private final AtomicInteger destroyed = new AtomicInteger();

        public int reserve() {
            synchronized (recorded) {
                recorded.add("");
                return recorded.size() - 1;
            }
        }

        public void record(final int index, final String value) {
            recorded.set(index, value);
        }

        public String recorded(final int index) {
            return recorded.get(index);
        }

        public void destroyed() {
            destroyed.incrementAndGet();
        }

        public int getDestroyed() {
            return destroyed.get();
        }
    }

    @ApplicationScoped
    public static class Values {
        @Inject
        private RequestValue requestValue;

        @Inject
        private SessionValue sessionValue;

        public void set() {
            requestValue.setValue("request");
            sessionValue.setValue("session");
        }

        public String read() {
            return read(requestValue) + " " + read(sessionValue);
        }

        private static String read(final Value value) {
            try {
                return value.getValue();
            } catch (final RuntimeException e) { // the context of the bean is not active for instance
                return e.getClass().getSimpleName();
            }
        }
    }

    @WebServlet(urlPatterns = "/async", asyncSupported = true)
    public static class AsyncServlet extends HttpServlet {
        @Inject
        private Values values;

        @Inject
        private Recorder recorder;

        @Override
        protected void doGet(final HttpServletRequest request, final HttpServletResponse response) throws IOException {
            values.set();

            final AsyncContext asyncContext = request.startAsync();
            switch (request.getParameter("mode")) {
                case "task":
                    asyncContext.start(() -> {
                        print(asyncContext, values.read());
                        asyncContext.complete();
                    });
                    break;
                case "dispatch":
                    asyncContext.dispatch("/target");
                    break;
                case "dispatch-from-task":
                    asyncContext.start(() -> asyncContext.dispatch("/target"));
                    break;
                case "listener":
                    final int index = recorder.reserve();
                    asyncContext.addListener(new AsyncListener() {
                        @Override
                        public void onComplete(final AsyncEvent event) {
                            recorder.record(index, "complete " + values.read());
                        }

                        @Override
                        public void onTimeout(final AsyncEvent event) {
                            // no-op
                        }

                        @Override
                        public void onError(final AsyncEvent event) {
                            // no-op
                        }

                        @Override
                        public void onStartAsync(final AsyncEvent event) {
                            // no-op
                        }
                    });
                    asyncContext.start(() -> {
                        print(asyncContext, String.valueOf(index));
                        asyncContext.complete();
                    });
                    break;
                case "request-listener":
                    final int listenerIndex = recorder.reserve();
                    request.setAttribute(RequestListener.INDEX, listenerIndex);
                    asyncContext.start(() -> {
                        print(asyncContext, String.valueOf(listenerIndex));
                        asyncContext.complete();
                    });
                    break;
                case "filter":
                    // completed by the filter
                    break;
                default:
                    throw new IllegalArgumentException(request.getParameter("mode"));
            }
        }

        private static void print(final AsyncContext asyncContext, final String value) {
            try {
                asyncContext.getResponse().getWriter().print(value);
            } catch (final IOException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    @WebServlet(urlPatterns = "/target", asyncSupported = true)
    public static class TargetServlet extends HttpServlet {
        @Inject
        private Values values;

        @Override
        protected void doGet(final HttpServletRequest request, final HttpServletResponse response) throws IOException {
            response.getWriter().print(values.read());
        }
    }

    @WebServlet(urlPatterns = "/recorded")
    public static class RecordedServlet extends HttpServlet {
        @Inject
        private Recorder recorder;

        @Override
        protected void doGet(final HttpServletRequest request, final HttpServletResponse response) throws IOException {
            response.getWriter().print("destroyed".equals(request.getParameter("mode"))
                    ? String.valueOf(recorder.getDestroyed())
                    : recorder.recorded(Integer.parseInt(request.getParameter("index"))));
        }
    }

    @WebListener
    public static class RequestListener implements ServletRequestListener {
        private static final String INDEX = RequestListener.class.getName() + ".index";

        @Inject
        private Values values;

        @Inject
        private Recorder recorder;

        @Override
        public void requestDestroyed(final ServletRequestEvent event) {
            final Object index = event.getServletRequest().getAttribute(INDEX);
            if (index != null) {
                recorder.record((Integer) index, "destroyed " + values.read());
            }
        }
    }

    @WebFilter(urlPatterns = "/async", asyncSupported = true, dispatcherTypes = DispatcherType.REQUEST)
    public static class AfterChainFilter implements Filter {
        @Inject
        private Values values;

        @Override
        public void doFilter(final ServletRequest request, final ServletResponse response, final FilterChain chain) throws IOException, ServletException {
            chain.doFilter(request, response);
            if ("filter".equals(request.getParameter("mode"))) {
                response.getWriter().print(values.read());
                request.getAsyncContext().complete();
            }
        }
    }
}
