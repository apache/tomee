/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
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
package org.apache.tomee.webservices;

import jakarta.servlet.ServletRegistration;
import org.apache.catalina.servlets.DefaultServlet;
import org.apache.openejb.server.cxf.rs.CxfRsHttpListener;
import org.apache.openejb.server.httpd.ServletRequestAdapter;
import org.apache.openejb.server.httpd.ServletResponseAdapter;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.io.InputStream;

public class CXFJAXRSFilter implements Filter {
    private final CxfRsHttpListener delegate;
    private final String[] welcomeFiles;

    public CXFJAXRSFilter(final CxfRsHttpListener delegate, final String[] welcomeFiles) {
        this.delegate = delegate;

        this.welcomeFiles = new String[welcomeFiles.length];
        for (int i = 0; i < welcomeFiles.length; i++) {
            this.welcomeFiles[i] = '/' + welcomeFiles[i];
        }
    }

    @Override
    public void doFilter(final ServletRequest request, final ServletResponse response, final FilterChain chain) throws IOException, ServletException {
        if (!HttpServletRequest.class.isInstance(request)) {
            chain.doFilter(request, response);
            return;
        }

        final HttpServletRequest httpServletRequest = HttpServletRequest.class.cast(request);
        // the filter of another application may have been called before this one, see UnmatchedPathResponse
        final HttpServletResponse httpServletResponse = response instanceof UnmatchedPathResponse unmatched
                ? HttpServletResponse.class.cast(unmatched.getResponse()) : HttpServletResponse.class.cast(response);

        if (!this.delegate.isCXFResource(httpServletRequest)) {
            chain.doFilter(request, isUnmatchedPath(httpServletRequest) ? new UnmatchedPathResponse(httpServletResponse) : response);
            return;
        }

        // if a servlet matched it always has priority over JAX-RS endpoints, see TOMEE-4406
        if (!defaultServletMatched(httpServletRequest)) {
            chain.doFilter(request, response);
            return;
        }

        // Try to figure out if Tomcat DefaultServlet would handle this request
        if (CxfRsHttpListener.TRY_STATIC_RESOURCES) {
            try (final InputStream staticContent = delegate.findStaticContent(httpServletRequest, welcomeFiles)) {
                if (staticContent != null) {
                    chain.doFilter(request, response);
                    return;
                }
            }
        }

        // else 100% JAXRS
        try {
            delegate.doInvoke(
                    new ServletRequestAdapter(httpServletRequest, httpServletResponse, request.getServletContext()),
                    new ServletResponseAdapter(httpServletResponse));
        } catch (final Exception e) {
            throw new ServletException("Error processing webservice request", e);
        }
    }

    /**
     * Checks if nothing serves the path of a request no JAX-RS resource matched: only the read-only tomcat
     * DefaultServlet is left and there is no static content.
     *
     * @param request the HttpServletRequest to check
     * @return true if the answer has to be a 404 whatever the HTTP method is
     */
    private boolean isUnmatchedPath(final HttpServletRequest request) throws IOException {
        // DefaultServlet already answers these ones properly, and a wrapped response would disable sendfile
        if ("GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod())) {
            return false;
        }

        // only container resources (MicroProfile Health) are deployed here, the path is outside of any application
        if (!delegate.hasApplicationResources()) {
            return false;
        }

        final ServletRegistration servletRegistration = request.getServletContext().getServletRegistration(
                request.getHttpServletMapping().getServletName());
        if (servletRegistration == null
                || !DefaultServlet.class.getName().equals(servletRegistration.getClassName())
                || "false".equalsIgnoreCase(servletRegistration.getInitParameter("readonly"))) {
            return false;
        }

        // the path DefaultServlet looks up: decoded, and already the one of the welcome file if there is one
        final String path = request.getServletPath() + (request.getPathInfo() == null ? "" : request.getPathInfo());
        if (path.isEmpty() || path.endsWith("/")) {
            return true;
        }
        try (final InputStream staticContent = request.getServletContext().getResourceAsStream(path)) {
            return staticContent == null;
        }
    }

    /**
     * Checks if the request matched a defined servlet mapping,
     * this also tries to detect if the servlet path has been rewritten because of a possible &lt;welcome-file&gt;
     *
     * @param request the HttpServletRequest to check
     * @return true if the servlet request is mapped to the tomcat default servlet
     */
    private boolean defaultServletMatched(final HttpServletRequest request) {
        // First we ask nicely if the request was mapped to the default servlet
        ServletRegistration servletRegistration = request.getServletContext().getServletRegistration(
                request.getHttpServletMapping().getServletName());

        if ("default".equals(servletRegistration.getName())) {
            return true;
        }

        // See TOMEE-4424, we try to detect if tomcat rewrote this request to a welcome-file
        // because no servlet/static resource matched the request directly
        // otherwise requests like `GET /api/users/` are broken if a welcome-file is defined
        boolean welcomeFileRewriteDetected = false;
        for (final String welcomeFile : welcomeFiles) {
            // welcomeFile was not on requestUri but is now on servlet path, so a rewrite happened
            if (!request.getRequestURI().endsWith(welcomeFile) && request.getServletPath().endsWith(welcomeFile)) {
                welcomeFileRewriteDetected = true;
                break;
            }
        }

        return welcomeFileRewriteDetected;
    }

    /**
     * DefaultServlet rejects the method (405) before it looks up the path, JAX-RS requires a 404 if no resource matches.
     * The chain still has to be called since the filter of another application can match the request.
     */
    private static final class UnmatchedPathResponse extends HttpServletResponseWrapper {
        private UnmatchedPathResponse(final HttpServletResponse response) {
            super(response);
        }

        @Override
        public void addHeader(final String name, final String value) {
            // DefaultServlet adds it right before the 405, and tomcat 10.1 can't remove a header afterwards
            if (!"Allow".equalsIgnoreCase(name)) {
                super.addHeader(name, value);
            }
        }

        @Override
        public void sendError(final int status) throws IOException {
            if (status == SC_METHOD_NOT_ALLOWED) {
                super.sendError(SC_NOT_FOUND);
            } else {
                super.sendError(status);
            }
        }

        @Override
        public void sendError(final int status, final String message) throws IOException {
            if (status == SC_METHOD_NOT_ALLOWED) {
                sendError(status);
            } else {
                super.sendError(status, message);
            }
        }
    }
}
