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
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
package org.apache.openejb.arquillian.tests.jaxrs.notfound;

import jakarta.ws.rs.ApplicationPath;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Application;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.container.test.api.OperateOnDeployment;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.arquillian.test.api.ArquillianResource;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.asset.StringAsset;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Collections;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * TOMEE-4659: a path no resource matches is a 404 whatever the HTTP method is.
 */
@RunWith(Arquillian.class)
public class UnmatchedPathTest {
    private static final String WEB_APP = "<web-app xmlns=\"https://jakarta.ee/xml/ns/jakartaee\" version=\"6.0\">";

    @Deployment(name = "root", testable = false)
    public static WebArchive root() {
        return ShrinkWrap.create(WebArchive.class, "unmatched-root.war")
                .addClasses(RootApplication.class, RootResource.class, ApiApplication.class, ApiResource.class)
                .addAsWebResource(new StringAsset("static"), "file.txt")
                .addAsWebResource(new StringAsset("static"), "a file.txt")
                .addAsWebResource(new StringAsset("static"), "welcome/index.html");
    }

    @Deployment(name = "api", testable = false)
    public static WebArchive api() {
        return ShrinkWrap.create(WebArchive.class, "unmatched-api.war")
                .addClasses(ApiApplication.class, ApiResource.class);
    }

    @Deployment(name = "webxml", testable = false)
    public static WebArchive webXml() {
        return ShrinkWrap.create(WebArchive.class, "unmatched-webxml.war")
                .addClasses(WebXmlApplication.class, RootResource.class)
                .setWebXML(new StringAsset(WEB_APP +
                        "<servlet>" +
                        "<servlet-name>rest</servlet-name>" +
                        "<servlet-class>org.apache.openejb.server.rest.OpenEJBRestServlet</servlet-class>" +
                        "<init-param>" +
                        "<param-name>jakarta.ws.rs.Application</param-name>" +
                        "<param-value>" + WebXmlApplication.class.getName() + "</param-value>" +
                        "</init-param>" +
                        "</servlet>" +
                        "<servlet-mapping>" +
                        "<servlet-name>rest</servlet-name>" +
                        "<url-pattern>/*</url-pattern>" +
                        "</servlet-mapping>" +
                        "</web-app>"));
    }

    @Deployment(name = "writable", testable = false)
    public static WebArchive writable() {
        return ShrinkWrap.create(WebArchive.class, "unmatched-writable.war")
                .addClasses(RootApplication.class, RootResource.class)
                .setWebXML(new StringAsset(WEB_APP +
                        "<servlet>" +
                        "<servlet-name>default</servlet-name>" +
                        "<servlet-class>org.apache.catalina.servlets.DefaultServlet</servlet-class>" +
                        "<init-param>" +
                        "<param-name>readonly</param-name>" +
                        "<param-value>false</param-value>" +
                        "</init-param>" +
                        "</servlet>" +
                        "<servlet-mapping>" +
                        "<servlet-name>default</servlet-name>" +
                        "<url-pattern>/</url-pattern>" +
                        "</servlet-mapping>" +
                        "</web-app>"));
    }

    @Test
    @OperateOnDeployment("root")
    public void unmatchedPath(@ArquillianResource final URL base) throws IOException {
        assertNotFound(base, "missing/put");
        assertNotFound(base, "api/missing");
    }

    @Test
    @OperateOnDeployment("webxml")
    public void unmatchedPathWithServletMapping(@ArquillianResource final URL base) throws IOException {
        assertNotFound(base, "missing/put");
        assertStatus(200, "PUT", base, "root");
    }

    @Test
    @OperateOnDeployment("root")
    public void matchedPath(@ArquillianResource final URL base) throws IOException {
        assertStatus(200, "PUT", base, "root");
        assertStatus(405, "DELETE", base, "root");
        // the filter of RootApplication is called too
        assertStatus(200, "PUT", base, "api/resource");
        assertStatus(405, "DELETE", base, "api/resource");
    }

    @Test
    @OperateOnDeployment("root")
    public void staticContent(@ArquillianResource final URL base) throws IOException {
        assertStatus(200, "GET", base, "file.txt");
        assertStatus(405, "PUT", base, "file.txt");
        assertStatus(200, "GET", base, "a%20file.txt");
        assertStatus(405, "PUT", base, "a%20file.txt");
        assertStatus(200, "GET", base, "welcome/");
        assertStatus(405, "PUT", base, "welcome/");
    }

    @Test
    @OperateOnDeployment("api")
    public void outsideOfTheApplication(@ArquillianResource final URL base) throws IOException {
        assertNotFound(base, "api/missing");
        assertStatus(405, "PUT", base, "missing");
    }

    @Test
    @OperateOnDeployment("writable")
    public void writableDefaultServlet(@ArquillianResource final URL base) throws IOException {
        assertStatus(201, "PUT", base, "created.txt");
        assertStatus(200, "GET", base, "created.txt");
        assertStatus(204, "DELETE", base, "created.txt");
    }

    private static void assertNotFound(final URL base, final String path) throws IOException {
        for (final String method : new String[]{"GET", "POST", "PUT", "DELETE"}) {
            assertNull(assertStatus(404, method, base, path).getHeaderField("Allow"));
        }
    }

    private static HttpURLConnection assertStatus(final int status, final String method, final URL base, final String path) throws IOException {
        final HttpURLConnection connection = (HttpURLConnection) new URL(base.toExternalForm() + path).openConnection();
        connection.setRequestMethod(method);
        if ("PUT".equals(method)) {
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "text/plain");
            connection.getOutputStream().write('t');
        }
        assertEquals(method + " " + path, status, connection.getResponseCode());
        return connection;
    }

    @ApplicationPath("/")
    public static class RootApplication extends Application {
        @Override
        public Set<Class<?>> getClasses() {
            return Collections.singleton(RootResource.class);
        }
    }

    @ApplicationPath("api")
    public static class ApiApplication extends Application {
        @Override
        public Set<Class<?>> getClasses() {
            return Collections.singleton(ApiResource.class);
        }
    }

    public static class WebXmlApplication extends Application {
        @Override
        public Set<Class<?>> getClasses() {
            return Collections.singleton(RootResource.class);
        }
    }

    @Path("root")
    public static class RootResource {
        @GET
        public String get() {
            return "get";
        }

        @PUT
        public String put(final String value) {
            return value;
        }
    }

    @Path("resource")
    public static class ApiResource {
        @PUT
        public String put(final String value) {
            return value;
        }
    }
}
