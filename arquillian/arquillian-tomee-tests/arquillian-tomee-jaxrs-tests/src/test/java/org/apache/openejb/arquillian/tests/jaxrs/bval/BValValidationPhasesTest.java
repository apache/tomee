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

import jakarta.enterprise.context.RequestScoped;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.executable.ExecutableType;
import jakarta.validation.executable.ValidateOnExecution;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.client.WebTarget;
import jakarta.ws.rs.core.MediaType;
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
import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * Jakarta REST 4.0 chapter 7 validation phases on resources the JAX-RS runtime validates (plain classes) and on
 * CDI beans (TOMEE-4742): exception responses are not return values, resource methods shaped like getters are not
 * properties of the resource and {@code @ValidateOnExecution} only applies to the executable validation.
 */
@RunWith(Arquillian.class)
public class BValValidationPhasesTest {
    @ArquillianResource
    private URL base;

    @Deployment(testable = false)
    public static WebArchive war() {
        return ShrinkWrap.create(WebArchive.class, "BValValidationPhasesTest.war")
            .addClasses(ConstrainedReturnResource.class, GetterResource.class, CdiGetterResource.class,
                Item.class, NoExecutableValidationResource.class)
            .addAsWebInfResource(new StringAsset("<beans bean-discovery-mode=\"annotated\" />"), "beans.xml");
    }

    @Test
    public void invalidParameterOfMethodWithConstrainedReturnValueIsBadRequest() {
        assertEquals(400, target().path("constrained/echo").request()
            .post(Entity.entity("too long", MediaType.TEXT_PLAIN_TYPE)).getStatus());
    }

    @Test
    public void validCallWithInvalidReturnValueIsInternalServerError() {
        assertEquals("ok", target().path("constrained/echo").request()
            .post(Entity.entity("ok", MediaType.TEXT_PLAIN_TYPE), String.class));
        assertEquals(500, target().path("constrained/echo").queryParam("drop", true).request()
            .post(Entity.entity("ok", MediaType.TEXT_PLAIN_TYPE)).getStatus());
    }

    @Test
    public void mappedExceptionOfMethodWithConstrainedReturnValueKeepsItsStatus() {
        assertEquals(404, target().path("constrained/missing").request().get().getStatus());
    }

    @Test
    public void getterShapedResourceMethodIsInvokedOnce() {
        assertEquals("call-1", target().path("getter").request(MediaType.APPLICATION_JSON_TYPE)
            .get(Item[].class)[0].getName());
    }

    @Test
    public void invalidReturnValueOfGetterShapedResourceMethodIsInternalServerError() {
        assertEquals(500, target().path("getter").queryParam("invalid", true)
            .request(MediaType.APPLICATION_JSON_TYPE).get().getStatus());
    }

    @Test
    public void getterShapedResourceMethodOfCdiBeanIsInvokedOnce() {
        assertEquals("call-1", target().path("cdi-getter").request(MediaType.APPLICATION_JSON_TYPE)
            .get(Item[].class)[0].getName());
    }

    @Test
    public void validateOnExecutionNoneKeepsResourceValidation() {
        // the parameter is not validated, the field still is
        assertEquals("ok", target().path("no-executable-validation").queryParam("q", "ok")
            .queryParam("p", "too long").request().get(String.class));
        assertEquals(400, target().path("no-executable-validation").request().get().getStatus());
    }

    private WebTarget target() {
        return ClientBuilder.newClient().target(base.toExternalForm());
    }

    @Path("constrained")
    public static class ConstrainedReturnResource {
        @POST
        @Path("echo")
        @NotNull
        public String echo(@QueryParam("drop") final boolean drop, @Size(max = 3) final String value) {
            return drop ? null : value;
        }

        @GET
        @Path("missing")
        @NotNull
        @Produces(MediaType.APPLICATION_JSON)
        public Item missing() {
            throw new NotFoundException();
        }
    }

    @Path("getter")
    public static class GetterResource {
        @QueryParam("invalid")
        private boolean invalid;

        private int calls;

        @GET
        @Valid
        @Produces(MediaType.APPLICATION_JSON)
        public List<Item> getItems() {
            return List.of(new Item(invalid ? null : "call-" + ++calls));
        }
    }

    @Path("cdi-getter")
    @RequestScoped
    public static class CdiGetterResource {
        private int calls;

        @GET
        @Valid
        @Produces(MediaType.APPLICATION_JSON)
        public List<Item> getItems() {
            return List.of(new Item("call-" + ++calls));
        }
    }

    @Path("no-executable-validation")
    public static class NoExecutableValidationResource {
        @QueryParam("q")
        @NotNull
        private String query;

        @GET
        @ValidateOnExecution(type = ExecutableType.NONE)
        public String get(@QueryParam("p") @Size(max = 3) final String parameter) {
            return query;
        }
    }

    public static class Item {
        @NotNull
        private String name;

        public Item() {
            // no-op
        }

        public Item(final String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }
}
