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

import org.apache.catalina.core.StandardContext;
import org.apache.coyote.AbstractProtocol;
import org.apache.openejb.loader.Files;
import org.apache.openejb.util.NetworkUtil;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.asset.EmptyAsset;
import org.jboss.shrinkwrap.api.exporter.ZipExporter;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;

import jakarta.enterprise.context.SessionScoped;
import jakarta.inject.Inject;
import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.File;
import java.io.IOException;
import java.io.Serializable;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

/**
 * The session context bound to a thread is the one of the session of the current request. The connector
 * has a single thread, so that all requests of a test run on it.
 */
public class SessionContextBindingTest {
    @Test
    public void crossContextInclude() throws Exception {
        crossContext("/dispatching/include");
    }

    @Test
    public void crossContextForward() throws Exception {
        crossContext("/dispatching/forward");
    }

    private void crossContext(final String path) throws Exception {
        try (final Container container = start()) {
            deploy(container, "target", SessionValue.class, TargetServlet.class);
            deploy(container, "dispatching", DispatchingServlet.class);
            StandardContext.class.cast(container.getTomcat().getHost().findChild("/dispatching")).setCrossContext(true);

            assertEquals("first", get(client(), container, path + "?value=first"));
            assertNotEquals("first", get(client(), container, path));

            final HttpClient second = client();
            assertEquals("second", get(second, container, path + "?value=second"));
            assertEquals("first", get(client(), container, path + "?value=first"));
            assertNotEquals("first", get(second, container, path));
        }
    }

    /**
     * A request ends another session than its own.
     */
    @Test
    public void invalidationOfAnotherSession() throws Exception {
        try (final Container container = start()) {
            deploy(container, "target", SessionValue.class, TargetServlet.class);

            final HttpClient second = client();
            assertEquals("second", get(second, container, "/target/target?value=second"));
            assertEquals("first", get(client(), container, "/target/target?value=first&keep=true"));
            assertEquals("second", get(second, container, "/target/target?invalidate=true"));
            assertEquals("second", get(second, container, "/target/target"));
        }
    }

    private static Container start() throws Exception {
        final Container container = new Container(new Configuration().http(NetworkUtil.getNextAvailablePort()));
        final AbstractProtocol<?> protocol = AbstractProtocol.class.cast(container.getTomcat().getConnector().getProtocolHandler());
        protocol.setMinSpareThreads(1);
        protocol.setMaxThreads(1);
        return container;
    }

    private static void deploy(final Container container, final String name, final Class<?>... classes) throws Exception {
        final File war = new File(Files.mkdirs(new File("target/" + SessionContextBindingTest.class.getSimpleName())), name + ".war");
        ShrinkWrap.create(WebArchive.class, war.getName())
                .addClasses(classes)
                .addAsWebInfResource(EmptyAsset.INSTANCE, "beans.xml")
                .as(ZipExporter.class)
                .exportTo(war, true);
        container.deploy(name, war);
    }

    private static HttpClient client() {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .cookieHandler(new CookieManager())
                .build();
    }

    private static String get(final HttpClient client, final Container container, final String path) throws Exception {
        final URI uri = URI.create("http://localhost:" + container.getConfiguration().getHttpPort() + path);
        return client.send(HttpRequest.newBuilder(uri).build(), BodyHandlers.ofString()).body();
    }

    @SessionScoped
    public static class SessionValue implements Serializable {
        private String value;

        public String getValue() {
            return value;
        }

        public void setValue(final String value) {
            this.value = value;
        }
    }

    @WebServlet(urlPatterns = {"/include", "/forward"})
    public static class DispatchingServlet extends HttpServlet {
        @Override
        protected void doGet(final HttpServletRequest request, final HttpServletResponse response) throws ServletException, IOException {
            final var dispatcher = request.getServletContext().getContext("/target").getRequestDispatcher("/target");
            if ("/forward".equals(request.getServletPath())) {
                dispatcher.forward(request, response);
            } else {
                dispatcher.include(request, response);
            }
        }
    }

    @WebServlet(urlPatterns = "/target")
    public static class TargetServlet extends HttpServlet {
        private static volatile HttpSession kept;

        @Inject
        private SessionValue sessionValue;

        @Override
        protected void doGet(final HttpServletRequest request, final HttpServletResponse response) throws IOException {
            if (request.getParameter("value") != null) {
                request.getSession();
                sessionValue.setValue(request.getParameter("value"));
            }
            if (request.getParameter("keep") != null) {
                kept = request.getSession();
            }
            if (request.getParameter("invalidate") != null) {
                kept.invalidate();
            }
            response.getWriter().print(read());
        }

        private String read() {
            try {
                return sessionValue.getValue();
            } catch (final RuntimeException e) { // the context is not active
                return e.getClass().getSimpleName();
            }
        }
    }
}
