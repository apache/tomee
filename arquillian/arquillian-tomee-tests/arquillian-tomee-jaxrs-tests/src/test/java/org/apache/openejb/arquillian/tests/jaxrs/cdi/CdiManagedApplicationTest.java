/*
 *     Licensed to the Apache Software Foundation (ASF) under one or more
 *     contributor license agreements.  See the NOTICE file distributed with
 *     this work for additional information regarding copyright ownership.
 *     The ASF licenses this file to You under the Apache License, Version 2.0
 *     (the "License"); you may not use this file except in compliance with
 *     the License.  You may obtain a copy of the License at
 *
 *        http://www.apache.org/licenses/LICENSE-2.0
 *
 *     Unless required by applicable law or agreed to in writing, software
 *     distributed under the License is distributed on an "AS IS" BASIS,
 *     WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *     See the License for the specific language governing permissions and
 *     limitations under the License.
 */
package org.apache.openejb.arquillian.tests.jaxrs.cdi;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.RequestScoped;
import jakarta.ws.rs.ApplicationPath;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.MatrixParam;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.WebTarget;
import jakarta.ws.rs.core.Application;
import jakarta.ws.rs.core.Context;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.arquillian.test.api.ArquillianResource;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.asset.StringAsset;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.URL;
import java.util.Set;

import static org.junit.Assert.assertEquals;

/**
 * An {@link Application} subclass that is a CDI bean, with a singleton that has no resource constructor,
 * as in the Jakarta EE Platform TCK com.sun.ts.tests.jaxrs.platform.managedbean299 (TOMEE-4742).
 */
@RunWith(Arquillian.class)
public class CdiManagedApplicationTest {
    @ArquillianResource
    private URL base;

    @Deployment(testable = false)
    public static WebArchive war() {
        return ShrinkWrap.create(WebArchive.class, "CdiManagedApplicationTest.war")
            .addClass(CdiManagedApplicationTest.class)
            .addClasses(ManagedApplication.class, ApplicationHolder.class, RequestScopedResource.class)
            .addAsWebInfResource(new StringAsset("<beans bean-discovery-mode=\"all\" />"), "beans.xml");
    }

    @Test
    public void applicationIsTheManagedBean() { // the singleton holder lets the application deploy, @PostConstruct ran on it
        assertEquals("1000", target().path("resource/app").request().get(String.class));
    }

    @Test
    public void contextApplicationFieldDelegatesToTheApplication() {
        assertEquals("1000", target().path("resource/field").request().get(String.class));
    }

    @Test
    public void paramFieldOfRequestScopedResource() {
        assertEquals("tomee", target().path("resource/matrix").matrixParam("matrix", "tomee").request().get(String.class));
    }

    private WebTarget target() {
        return ClientBuilder.newClient().target(base.toExternalForm()).path("api");
    }

    @ApplicationScoped
    @ApplicationPath("api")
    public static class ManagedApplication extends Application {
        private int value;

        @PostConstruct
        public void init() {
            value = 1000;
        }

        public int getValue() {
            return value;
        }

        @Override
        public Set<Class<?>> getClasses() {
            return Set.of(RequestScopedResource.class);
        }

        @Override
        public Set<Object> getSingletons() {
            return Set.of(new ApplicationHolder(this));
        }
    }

    public static class ApplicationHolder { // no resource constructor, it can only be used as the given instance
        private final ManagedApplication application;

        public ApplicationHolder(final ManagedApplication application) {
            this.application = application;
        }

        public int getValue() {
            return application.getValue();
        }
    }

    @RequestScoped
    @Path("resource")
    public static class RequestScopedResource {
        @Context
        private Application injectedApplication;

        @MatrixParam("matrix")
        private String matrix;

        @GET
        @Path("app")
        public String app(@Context final Application application) {
            return String.valueOf(ApplicationHolder.class.cast(application.getSingletons().iterator().next()).getValue());
        }

        @GET
        @Path("field")
        public String field() {
            return String.valueOf(ApplicationHolder.class.cast(injectedApplication.getSingletons().iterator().next()).getValue());
        }

        @GET
        @Path("matrix")
        public String matrix() {
            return matrix;
        }
    }
}
