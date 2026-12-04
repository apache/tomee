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
import org.apache.openejb.loader.Files;
import org.apache.openejb.loader.JarLocation;
import org.apache.openejb.util.NetworkUtil;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.asset.EmptyAsset;
import org.jboss.shrinkwrap.api.exporter.ZipExporter;
import org.jboss.shrinkwrap.api.spec.EnterpriseArchive;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.RequestScoped;
import jakarta.enterprise.context.SessionScoped;
import jakarta.inject.Inject;
import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.Context;
import java.io.File;
import java.io.IOException;
import java.io.Serializable;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;

import static org.junit.Assert.assertEquals;

/**
 * Tomcat binds a thread to a web application again when the thread is in the middle of a request and
 * its context class loader is not the one of that web application. The request keeps its contexts
 * when such a nested binding ends.
 */
public class NestedContextBindingTest {
    /**
     * A JAX-RS resource does not run with the class loader of the web application as thread context
     * class loader, so a call into the session binds the thread again.
     */
    @Test
    public void sessionIdValidation() throws Exception {
        assertEquals("request session", callFromResource("valid"));
    }

    /**
     * The session context is destroyed at the end of the request that invalidated the session.
     */
    @Test
    public void sessionInvalidation() throws Exception {
        assertEquals("request session", callFromResource("invalidate"));
    }

    /**
     * A web application of an EAR includes a servlet of another web application of that EAR. The
     * beans are in a library of the EAR and resolved in its contexts, which the two share.
     */
    @Test
    public void crossContextIncludeInEar() throws Exception {
        final File ear = new File(Files.mkdirs(new File("target/" + NestedContextBindingTest.class.getSimpleName())), "app.ear");
        ShrinkWrap.create(EnterpriseArchive.class, ear.getName())
                .addAsLibrary(ShrinkWrap.create(JavaArchive.class, "library.jar")
                        .addClasses(Value.class, RequestValue.class, SessionValue.class, Values.class)
                        .addAsManifestResource(EmptyAsset.INSTANCE, "beans.xml"))
                .addAsModule(ShrinkWrap.create(WebArchive.class, "including.war")
                        .addClass(IncludingServlet.class)
                        .addAsWebInfResource(EmptyAsset.INSTANCE, "beans.xml"))
                .addAsModule(ShrinkWrap.create(WebArchive.class, "included.war")
                        .addClass(IncludedServlet.class)
                        .addAsWebInfResource(EmptyAsset.INSTANCE, "beans.xml"))
                .as(ZipExporter.class)
                .exportTo(ear, true);

        try (final Container container = new Container(new Configuration().http(NetworkUtil.getNextAvailablePort()))) {
            container.deploy(ear.getName(), ear);
            StandardContext.class.cast(container.getTomcat().getHost().findChild("/including")).setCrossContext(true);

            assertEquals("included request session", get(client(), url(container, "/including/include")));
        }
    }

    private static String callFromResource(final String sessionCall) throws Exception {
        try (final Container container = new Container(new Configuration()
                .http(NetworkUtil.getNextAvailablePort())
                .property("openejb.container.additional.exclude", "org.apache.tomee.embedded.")
                .property("openejb.additional.include", "tomee-"))
                .deployPathsAsWebapp(JarLocation.jarLocation(NestedContextBindingTest.class))) {
            final String url = url(container, "/api/nested-binding/");
            final HttpClient client = client();

            // the first request creates the session, so that the second one comes with a valid session id
            assertEquals("request session", get(client, url + "none"));
            return get(client, url + sessionCall);
        }
    }

    private static String url(final Container container, final String path) {
        return "http://localhost:" + container.getConfiguration().getHttpPort() + path;
    }

    private static HttpClient client() {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .cookieHandler(new CookieManager())
                .build();
    }

    private static String get(final HttpClient client, final String url) throws Exception {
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
    }

    @SessionScoped
    public static class SessionValue extends Value {
    }

    /**
     * The scoped beans are resolved through the bean manager of the archive this bean is deployed in.
     */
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

    // served below the application path of ClasspathAsWebappTest.App
    @Path("nested-binding")
    public static class Resource {
        @Inject
        private Values values;

        @Context
        private HttpServletRequest request;

        @GET
        @Path("{sessionCall}")
        public String get(@PathParam("sessionCall") final String sessionCall) {
            values.set();
            if ("valid".equals(sessionCall)) {
                request.isRequestedSessionIdValid();
            } else if ("invalidate".equals(sessionCall)) {
                request.getSession().invalidate();
            }
            return values.read();
        }
    }

    @WebServlet(urlPatterns = "/include")
    public static class IncludingServlet extends HttpServlet {
        @Inject
        private Values values;

        @Override
        protected void doGet(final HttpServletRequest request, final HttpServletResponse response) throws ServletException, IOException {
            values.set();
            request.getServletContext().getContext("/included").getRequestDispatcher("/included").include(request, response);
            response.getWriter().print(values.read());
        }
    }

    @WebServlet(urlPatterns = "/included")
    public static class IncludedServlet extends HttpServlet {
        @Override
        protected void doGet(final HttpServletRequest request, final HttpServletResponse response) throws IOException {
            response.getWriter().print("included ");
        }
    }
}
