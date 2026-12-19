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
package org.apache.openejb.arquillian.tests.jaxrs.bval;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.RequestScoped;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.WebTarget;
import jakarta.ws.rs.core.Response;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.arquillian.test.api.ArquillianResource;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.asset.StringAsset;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.URL;

import static org.junit.Assert.assertEquals;

/**
 * The JAX-RS validation of the resource instance of a normal-scoped CDI resource validates the contextual instance,
 * not the client proxy CXF gets, whose fields are never set (TOMEE-4742).
 */
@RunWith(Arquillian.class)
public class BValNormalScopedResourceTest {
    @ArquillianResource
    private URL base;

    @Deployment(testable = false)
    public static WebArchive war() {
        return ShrinkWrap.create(WebArchive.class, "BValNormalScopedResourceTest.war")
            .addClass(BValNormalScopedResourceTest.class)
            .addClasses(ValidAppScopedResource.class, InvalidAppScopedResource.class, MixedResource.class)
            .addAsWebInfResource(new StringAsset("<beans bean-discovery-mode=\"all\" />"), "beans.xml");
    }

    @Test
    public void validFieldIsOk() {
        final Response response = target().path("valid").request().get();
        assertEquals(200, response.getStatus());
        assertEquals("valid", response.readEntity(String.class));
    }

    @Test
    public void invalidFieldIsBadRequest() {
        assertEquals(400, target().path("invalid").request().get().getStatus());
    }

    @Test
    public void validateResourceFieldsAlongsideCdiMethodParameters() {
        final WebTarget mixed = target().path("mixed");
        assertEquals("ok", mixed.queryParam("q", "ok").queryParam("value", "abc").request().get(String.class));
        assertEquals(400, mixed.queryParam("value", "abc").request().get().getStatus());
        assertEquals(400, mixed.queryParam("q", "ok").queryParam("value", "long").request().get().getStatus());
    }

    private WebTarget target() {
        return ClientBuilder.newClient().target(base.toExternalForm());
    }

    @Path("mixed")
    @RequestScoped
    public static class MixedResource {
        @QueryParam("q")
        @NotNull
        private String query;

        @GET
        public String get(@QueryParam("value") @Size(max = 3) final String value) {
            return query;
        }
    }

    @Path("valid")
    @ApplicationScoped
    public static class ValidAppScopedResource {
        @NotNull
        private String name = "valid";

        @GET
        public String get() {
            return name;
        }
    }

    @Path("invalid")
    @ApplicationScoped
    public static class InvalidAppScopedResource {
        @NotNull
        private String name;

        @GET
        public String get() {
            return "the resource instance is invalid";
        }
    }
}
