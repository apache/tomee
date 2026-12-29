/**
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
package org.apache.tomee.catalina.cdi;

import jakarta.enterprise.context.RequestScoped;

import org.apache.catalina.ThreadBindingListener;
import org.apache.openejb.cdi.WebappWebBeansContext;
import org.apache.webbeans.config.WebBeansContext;
import org.apache.webbeans.spi.ContextsService;

/**
 * For Tomcat, we need to implement a ThreadBindingListener to
 * release the ServletRequest in case of Async requests.
 * Tomcat only sends the requestDestroyed event only when the 'final'
 * detached response gets rendered. But this happens on a totally
 * different Thread.
 * Thus, in order to release e.g. locks on Conversations and prevent mem leaks
 * we need to end the request on unbind() as well.
 * The thread locals of the ContextsService are removed as well, like
 * BeginWebBeansListener does for synchronous requests.
 * Note that the ContextsService will do nothing if the Request was already
 * properly destroyed in standard synchronous Servlet Requests.
 * <p>
 * Tomcat also binds a thread that is in the middle of a request if its context
 * class loader is not the one of the web application at that time, e.g. when a
 * JAX-RS resource invalidates the session. The contexts of the running request
 * are not touched when such a nested binding ends.
 */
public class WebBeansThreadBindingListener implements ThreadBindingListener {

    private final ContextsService contextsService;
    private final ContextsService parentContextsService;
    private final ThreadBindingListener delegate;

    /**
     * How many times the current thread got bound while it already was in a request.
     */
    private final ThreadLocal<Integer> nestedBindings = new ThreadLocal<>();

    /**
     * Set if only the parent was in a request when the nested binding started. The contexts of this web application
     * don't belong to the running request then, so they are removed when the nested binding ends.
     */
    private final ThreadLocal<Boolean> nestedInParentOnly = new ThreadLocal<>();

    public WebBeansThreadBindingListener(WebBeansContext webBeansContext, ThreadBindingListener delegate) {
        this.contextsService = webBeansContext.getContextsService();
        this.parentContextsService = webBeansContext instanceof WebappWebBeansContext
                ? ((WebappWebBeansContext) webBeansContext).getParent().getContextsService()
                : null;
        this.delegate = delegate;
    }

    @Override
    public void bind() {
        if (isInRequest()) {
            final Integer nested = nestedBindings.get();
            if (nested == null && contextsService.getCurrentContext(RequestScoped.class, false) == null) {
                nestedInParentOnly.set(true);
            }
            nestedBindings.set(nested == null ? 1 : nested + 1);
        } else {
            nestedBindings.remove();
            nestedInParentOnly.remove();
        }
        delegate.bind();
    }

    /**
     * The request can also be the one of another web application of the same EAR.
     */
    private boolean isInRequest() {
        return contextsService.getCurrentContext(RequestScoped.class, false) != null
                || parentContextsService != null && parentContextsService.getCurrentContext(RequestScoped.class, false) != null;
    }

    @Override
    public void unbind() {
        final Integer nested = nestedBindings.get();
        if (nested != null) {
            if (nested > 1) {
                nestedBindings.set(nested - 1);
            } else {
                nestedBindings.remove();
                if (nestedInParentOnly.get() != null) {
                    nestedInParentOnly.remove();
                    try {
                        if (contextsService.getCurrentContext(RequestScoped.class, false) != null) {
                            contextsService.endContext(RequestScoped.class, null);
                        }
                    } finally {
                        contextsService.removeThreadLocals();
                    }
                }
            }
        } else {
            try {
                contextsService.endContext(RequestScoped.class, null);
                if (parentContextsService != null) { // end after child
                    parentContextsService.endContext(RequestScoped.class, null);
                }
            } finally {
                contextsService.removeThreadLocals();
                if (parentContextsService != null) {
                    parentContextsService.removeThreadLocals();
                }
            }
        }
        delegate.unbind();
    }
}
