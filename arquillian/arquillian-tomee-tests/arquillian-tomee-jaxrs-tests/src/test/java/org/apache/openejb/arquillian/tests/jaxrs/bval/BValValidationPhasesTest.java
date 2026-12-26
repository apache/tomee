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

import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Null;
import jakarta.validation.constraints.Size;
import jakarta.validation.executable.ExecutableType;
import jakarta.validation.executable.ValidateOnExecution;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NameBinding;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.client.WebTarget;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Provider;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.arquillian.test.api.ArquillianResource;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.asset.StringAsset;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.net.URL;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static org.junit.Assert.assertEquals;

/**
 * Jakarta REST 4.0 chapter 7 validation phases on resources the JAX-RS runtime validates (plain classes) and on
 * CDI beans (TOMEE-4742): exception responses are not return values, resource methods shaped like getters are not
 * properties of the resource unless {@code @ValidateOnExecution} turns off their validation on execution, and that
 * annotation only applies to the executable validation.
 */
@RunWith(Arquillian.class)
public class BValValidationPhasesTest {
    @ArquillianResource
    private URL base;

    @Deployment(testable = false)
    public static WebArchive war() {
        return ShrinkWrap.create(WebArchive.class, "BValValidationPhasesTest.war")
            .addClass(BValValidationPhasesTest.class)
            .addClasses(ConstrainedReturnResource.class, ConstrainedSubResource.class, GetterResource.class,
                SingletonProbe.class, DependentProbe.class, TransactionalResource.class,
                DisabledCdiGetter.class, GetterContract.class, ValidationProbe.class, CountChecks.class, CheckCounter.class,
                CdiGetterResource.class, CdiConstrainedReturnResource.class, Item.class,
                NoExecutableValidationResource.class, NoGetterValidationResource.class, CdiNoGetterValidationResource.class,
                NoMethodValidationGetterResource.class, GetterValidationResource.class, Unauthorized.class, UnauthorizedFilter.class,
                ConstrainedLocatorResource.class, LocatedResource.class)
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
    public void abortedRequestOfMethodWithConstrainedReturnValueKeepsItsStatus() {
        assertEquals(401, target().path("constrained/abort").request().get().getStatus());
    }

    @Test
    public void mappedExceptionOfSubResourceMethodWithConstrainedReturnValueKeepsItsStatus() {
        assertEquals(404, target().path("constrained/sub/missing").request().get().getStatus());
    }

    @Test
    public void mappedExceptionOfAsyncMethodWithConstrainedReturnValueKeepsItsStatus() {
        assertEquals(404, target().path("constrained/async-missing").request().get().getStatus());
    }

    @Test
    public void asyncMethodWithConstrainedReturnValueAnswersTheValueItCompletedWith() {
        assertEquals("ok", target().path("constrained/async").request().get(String.class));
    }

    @Test
    public void validCascadedAsyncValueIsOk() {
        assertEquals("ok", target().path("constrained/async-item").request(MediaType.APPLICATION_JSON_TYPE)
            .get(Item.class).getName());
    }

    @Test
    public void invalidCascadedAsyncValueIsInternalServerError() {
        assertEquals(500, target().path("constrained/async-item").queryParam("invalid", true)
            .request(MediaType.APPLICATION_JSON_TYPE).get().getStatus());
    }

    @Test
    public void subResourceOfLocatorWithConstrainedReturnValueIsInvoked() {
        assertEquals("ok", target().path("locator/sub").request().get(String.class));
    }

    @Test
    public void unmatchedPathBelowLocatorWithConstrainedReturnValueIsNotFound() {
        assertEquals(404, target().path("locator/sub/nomatch").request().get().getStatus());
    }

    @Test
    public void unmatchedMethodBelowLocatorWithConstrainedReturnValueIsMethodNotAllowed() {
        assertEquals(405, target().path("locator/sub").request()
            .post(Entity.entity("ok", MediaType.TEXT_PLAIN_TYPE)).getStatus());
    }

    @Test
    public void invalidParameterOfCdiMethodWithConstrainedReturnValueIsBadRequest() {
        assertEquals(400, target().path("cdi-constrained/echo").request()
            .post(Entity.entity("too long", MediaType.TEXT_PLAIN_TYPE)).getStatus());
        assertEquals("ok", target().path("cdi-constrained/echo").request()
            .post(Entity.entity("ok", MediaType.TEXT_PLAIN_TYPE), String.class));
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
    public void nullReturnValueOfPlainNotNullGetterIsInternalServerError() {
        assertEquals(500, target().path("getter/null").request().get().getStatus());
    }

    @Test
    public void getterShapedResourceMethodOfCdiBeanIsInvokedOnce() {
        assertEquals("call-1", target().path("cdi-getter").request(MediaType.APPLICATION_JSON_TYPE)
            .get(Item[].class)[0].getName());
    }

    @Test
    public void invalidReturnValueOfGetterShapedResourceMethodOfCdiBeanIsInternalServerError() {
        assertEquals(500, target().path("cdi-getter/null").request().get().getStatus());
    }

    @Test
    public void invalidCascadedReturnValueOfCdiGetterIsInternalServerError() {
        assertEquals(500, target().path("cdi-getter").queryParam("invalid", true)
            .request(MediaType.APPLICATION_JSON_TYPE).get().getStatus());
    }

    @Test
    public void nullResponseOfNotNullCdiGetterIsInternalServerError() {
        assertEquals(500, target().path("cdi-getter/null-response").request().get().getStatus());
    }

    @Test
    public void invalidResponseEntityOfGetterShapedResourceMethodOfCdiBeanIsInternalServerError() {
        assertEquals(500, target().path("cdi-getter/response").request(MediaType.APPLICATION_JSON_TYPE)
            .get().getStatus());
    }

    @Test
    public void validateOnExecutionNoneOfGetterShapedResourceMethodOfCdiBeanKeepsResourceValidation() {
        assertEquals(400, target().path("disabled-cdi-getter").request().get().getStatus());
    }

    @Test
    public void nonNullResponseViolatingPlainGetterConstraintIsInternalServerError() {
        assertEquals(500, target().path("getter/invalid-wrapper").request().get().getStatus());
    }

    @Test
    public void falseBooleanCdiGetterViolatesAssertTrue() {
        assertEquals(500, target().path("cdi-getter/ready").request().get().getStatus());
    }

    @Test
    public void invalidInheritedCdiGetterConstraintIsInternalServerError() {
        assertEquals(500, target().path("cdi-getter/inherited").request().get().getStatus());
    }

    @Test
    public void nonNullResponseViolatingWrapperConstraintIsInternalServerError() {
        assertEquals(500, target().path("cdi-getter/invalid-wrapper").request().get().getStatus());
    }

    @Test
    public void nonNullResponseDoesNotCascadeWithoutValid() {
        assertEquals(200, target().path("cdi-getter/wrapper").request().get().getStatus());
    }

    @Test
    public void emptyResponseSatisfiesNotNull() {
        assertEquals(204, target().path("cdi-getter/empty").request().get().getStatus());
    }

    @Test
    public void validResponseEntityOfCdiGetterIsOk() {
        assertEquals(200, target().path("cdi-getter/valid-response").request().get().getStatus());
    }

    @Test
    public void validateOnExecutionNoneSkipsResponseEntityValidation() {
        assertEquals(200, target().path("cdi-getter/none-response").request().get().getStatus());
    }

    @Test
    public void exceptionFromCdiGetterKeepsItsStatus() {
        assertEquals(404, target().path("cdi-getter/missing").request().get().getStatus());
    }

    @Test
    public void plainGetterCascadesExactlyOnce() {
        assertEquals(1, target().path("getter/probe").request(MediaType.APPLICATION_JSON_TYPE)
            .get(ValidationProbe.class).getChecks());
    }

    @Test
    public void pseudoScopedCdiResourcesCascadeExactlyOnce() {
        for (final String resource : List.of("dependent-probe", "singleton-probe")) {
            assertEquals(resource, 1, target().path(resource).request(MediaType.APPLICATION_JSON_TYPE)
                .get(ValidationProbe.class).getChecks());
        }
    }

    @Test
    public void transactionInterceptorDoesNotReplaceValidation() {
        assertEquals(400, target().path("transactional").request().get().getStatus());
    }

    @Test
    public void defaultCdiGetterCascadesExactlyOnce() {
        assertEquals(1, target().path("cdi-getter/default-probe").request(MediaType.APPLICATION_JSON_TYPE)
            .get(ValidationProbe.class).getChecks());
    }

    @Test
    public void explicitlyValidatedCdiGetterCascadesExactlyOnce() {
        assertEquals(1, target().path("cdi-getter/probe").request(MediaType.APPLICATION_JSON_TYPE)
            .get(ValidationProbe.class).getChecks());
    }

    @Test
    public void validateOnExecutionNoneKeepsResourceValidation() {
        // the parameter is not validated, the field still is
        assertEquals("ok", target().path("no-executable-validation").queryParam("q", "ok")
            .queryParam("p", "too long").request().get(String.class));
        assertEquals(400, target().path("no-executable-validation").request().get().getStatus());
        // nor is the return value
        assertEquals(204, target().path("no-executable-validation/null").queryParam("q", "ok")
            .request().get().getStatus());
    }

    @Test
    public void getterShapedResourceMethodExcludedFromExecutionValidationIsValidatedWithTheResource() {
        // as in the Jakarta EE Platform TCK com.sun.ts.tests.jaxrs.platform.beanvalidation.annotation
        for (final String resource : List.of("no-getter-validation", "cdi-no-getter-validation")) {
            for (final String method : List.of("getter", "nogetter")) {
                final WebTarget target = target().path(resource).path(method);
                assertEquals(resource + "/" + method, 400, target.queryParam("invalid", true)
                    .request(MediaType.APPLICATION_JSON_TYPE).get().getStatus());
                assertEquals(resource + "/" + method, "ok", target
                    .request(MediaType.APPLICATION_JSON_TYPE).get(Item.class).getName());
            }
        }
    }

    @Test
    public void validateOnExecutionNoneOfGetterShapedResourceMethodKeepsResourceValidation() {
        assertEquals(400, target().path("no-method-validation-getter").request().get().getStatus());
    }

    @Test
    public void getterShapedResourceMethodValidatedOnExecutionIsNotReadAsProperty() {
        assertEquals("call-1", target().path("getter-validation").request(MediaType.APPLICATION_JSON_TYPE)
            .get(Item.class).getName());
        assertEquals(500, target().path("getter-validation").queryParam("invalid", true)
            .request(MediaType.APPLICATION_JSON_TYPE).get().getStatus());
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

        @GET
        @Path("abort")
        @Unauthorized
        @NotNull
        public String abort() {
            return "invoked";
        }

        @GET
        @Path("async-missing")
        @NotNull
        public CompletionStage<String> asyncMissing() {
            return CompletableFuture.supplyAsync(() -> {
                throw new NotFoundException();
            });
        }

        @GET
        @Path("async")
        @NotNull
        public CompletionStage<String> async() {
            return CompletableFuture.supplyAsync(() -> "ok");
        }

        @GET
        @Path("async-item")
        @Valid
        @Produces(MediaType.APPLICATION_JSON)
        public CompletionStage<Item> asyncItem(@QueryParam("invalid") final boolean invalid) {
            return CompletableFuture.supplyAsync(() -> new Item(invalid ? null : "ok"));
        }

        @Path("sub")
        public ConstrainedSubResource sub() {
            return new ConstrainedSubResource();
        }
    }

    public static class ConstrainedSubResource {
        @GET
        @Path("missing")
        @NotNull
        public String missing() {
            throw new NotFoundException();
        }
    }

    @Path("locator")
    public static class ConstrainedLocatorResource {
        @Path("sub")
        @NotNull
        public LocatedResource sub() {
            return new LocatedResource();
        }
    }

    public static class LocatedResource {
        @GET
        public String get() {
            return "ok";
        }
    }

    @Path("cdi-constrained")
    @RequestScoped
    public static class CdiConstrainedReturnResource {
        @POST
        @Path("echo")
        @NotNull
        public String echo(@Size(max = 3) final String value) {
            return value;
        }
    }

    @NameBinding
    @Retention(RetentionPolicy.RUNTIME)
    @Target({ElementType.TYPE, ElementType.METHOD})
    public @interface Unauthorized {
    }

    @Provider
    @Unauthorized
    public static class UnauthorizedFilter implements ContainerRequestFilter {
        @Override
        public void filter(final ContainerRequestContext requestContext) {
            requestContext.abortWith(Response.status(Response.Status.UNAUTHORIZED).build());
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

        @GET
        @Path("null")
        @NotNull
        public String getNull() {
            return null;
        }

        @GET
        @Path("invalid-wrapper")
        @Null
        public Response getInvalidWrapper() {
            return Response.noContent().build();
        }

        @GET
        @Path("probe")
        @Valid
        @Produces(MediaType.APPLICATION_JSON)
        public ValidationProbe getProbe() {
            return new ValidationProbe();
        }
    }

    public interface GetterContract {
        @GET
        @Path("inherited")
        @Size(max = 3)
        String getURL();
    }

    @Constraint(validatedBy = CheckCounter.class)
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.FIELD)
    public @interface CountChecks {
        String message() default "validation probe";
        Class<?>[] groups() default {};
        Class<? extends Payload>[] payload() default {};
    }

    public static class CheckCounter implements ConstraintValidator<CountChecks, Runnable> {
        @Override
        public boolean isValid(final Runnable onCheck, final ConstraintValidatorContext context) {
            // A property getter may be read several times within a single validation pass.
            onCheck.run();
            return true;
        }
    }

    public static class ValidationProbe {
        private int checks;

        @CountChecks
        private final Runnable onCheck = () -> checks++;

        public int getChecks() {
            return checks;
        }

        public void setChecks(final int checks) {
            this.checks = checks;
        }
    }

    @Path("cdi-getter")
    @RequestScoped
    public static class CdiGetterResource implements GetterContract {
        @QueryParam("invalid")
        private boolean invalid;

        private int calls;

        @GET
        @Valid
        @Produces(MediaType.APPLICATION_JSON)
        public List<Item> getItems() {
            return List.of(new Item(invalid ? null : "call-" + ++calls));
        }

        @GET
        @Path("null")
        @NotNull
        public String getNull() {
            return null;
        }

        @GET
        @Path("null-response")
        @NotNull
        public Response getNullResponse() {
            return null;
        }

        @GET
        @Path("response")
        @Valid
        @Produces(MediaType.APPLICATION_JSON)
        public Response getResponse() {
            return Response.ok(new Item(null)).build();
        }

        @GET
        @Path("ready")
        @AssertTrue
        @Produces(MediaType.TEXT_PLAIN)
        public boolean isReady() {
            return false;
        }

        @Override
        public String getURL() {
            return "too long";
        }

        @GET
        @Path("invalid-wrapper")
        @Null
        public Response getInvalidWrapper() {
            return Response.noContent().build();
        }

        @GET
        @Path("wrapper")
        @NotNull
        public Response getWrapper() {
            return Response.ok(new Item(null), MediaType.APPLICATION_JSON_TYPE).build();
        }

        @GET
        @Path("empty")
        @NotNull
        public Response getEmpty() {
            return Response.noContent().build();
        }

        @GET
        @Path("valid-response")
        @Valid
        public Response getValidResponse() {
            return Response.ok(new Item("ok"), MediaType.APPLICATION_JSON_TYPE).build();
        }

        @GET
        @Path("default-probe")
        @Valid
        @Produces(MediaType.APPLICATION_JSON)
        public ValidationProbe getDefaultProbe() {
            return new ValidationProbe();
        }

        @GET
        @Path("probe")
        @Valid
        @ValidateOnExecution(type = ExecutableType.GETTER_METHODS)
        @Produces(MediaType.APPLICATION_JSON)
        public ValidationProbe getProbe() {
            return new ValidationProbe();
        }

        @GET
        @Path("none-response")
        @Valid
        @ValidateOnExecution(type = ExecutableType.NONE)
        public Response getDisabledResponse() {
            return Response.ok(new Item(null), MediaType.APPLICATION_JSON_TYPE).build();
        }

        @GET
        @Path("missing")
        @NotNull
        public String getMissing() {
            throw new NotFoundException();
        }
    }

    @Path("dependent-probe")
    @Dependent
    public static class DependentProbe {
        @GET
        @Valid
        @Produces(MediaType.APPLICATION_JSON)
        public ValidationProbe probe() {
            return new ValidationProbe();
        }
    }

    @Path("singleton-probe")
    @Singleton
    public static class SingletonProbe {
        @GET
        @Valid
        @Produces(MediaType.APPLICATION_JSON)
        public ValidationProbe probe() {
            return new ValidationProbe();
        }
    }

    @Path("transactional")
    @RequestScoped
    @Transactional
    public static class TransactionalResource {
        @GET
        public String echo(@QueryParam("value") @NotNull final String value) {
            return "ok";
        }
    }

    @Path("disabled-cdi-getter")
    @RequestScoped
    public static class DisabledCdiGetter {
        @GET
        @NotNull
        @ValidateOnExecution(type = ExecutableType.NONE)
        public String getNone() {
            return null;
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

        @GET
        @Path("null")
        @NotNull
        @ValidateOnExecution(type = ExecutableType.NONE)
        public String returnNull() { // not a getter, those are still validated with the resource
            return null;
        }
    }

    @Path("no-getter-validation")
    @ValidateOnExecution(type = ExecutableType.NON_GETTER_METHODS)
    public static class NoGetterValidationResource {
        @QueryParam("invalid")
        private boolean invalid;

        @GET
        @Path("nogetter")
        @Valid
        @Produces(MediaType.APPLICATION_JSON)
        public Item item() {
            return new Item(invalid ? null : "ok");
        }

        @GET
        @Path("getter")
        @Valid
        @Produces(MediaType.APPLICATION_JSON)
        public Item getItem() {
            return new Item(invalid ? null : "ok");
        }
    }

    @Path("cdi-no-getter-validation")
    @RequestScoped
    @ValidateOnExecution(type = ExecutableType.NON_GETTER_METHODS)
    public static class CdiNoGetterValidationResource {
        @QueryParam("invalid")
        private boolean invalid;

        @GET
        @Path("nogetter")
        @Valid
        @Produces(MediaType.APPLICATION_JSON)
        public Item item() {
            return new Item(invalid ? null : "ok");
        }

        @GET
        @Path("getter")
        @Valid
        @Produces(MediaType.APPLICATION_JSON)
        public Item getItem() {
            return new Item(invalid ? null : "ok");
        }
    }

    @Path("no-method-validation-getter")
    public static class NoMethodValidationGetterResource {
        @GET
        @NotNull
        @ValidateOnExecution(type = ExecutableType.NONE)
        public String getNull() {
            return null;
        }
    }

    @Path("getter-validation")
    @ValidateOnExecution(type = ExecutableType.GETTER_METHODS)
    public static class GetterValidationResource {
        @QueryParam("invalid")
        private boolean invalid;

        private int calls;

        @GET
        @Valid
        @Produces(MediaType.APPLICATION_JSON)
        public Item getItem() {
            return new Item(invalid ? null : "call-" + ++calls);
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
