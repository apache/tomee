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
package org.apache.tomee.microprofile.metrics;

import io.smallrye.metrics.SharedMetricRegistries;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import org.eclipse.microprofile.metrics.Counter;
import org.eclipse.microprofile.metrics.Metadata;
import org.eclipse.microprofile.metrics.MetricID;
import org.eclipse.microprofile.metrics.MetricRegistry;
import org.eclipse.microprofile.metrics.MetricUnits;
import org.eclipse.microprofile.metrics.Timer;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Servlet side of the MicroProfile Metrics REST metrics, used together with
 * {@link io.smallrye.metrics.jaxrs.JaxRsMetricsFilter} which stores the {@link MetricID} of the invoked
 * resource method on the request.
 * <p>
 * Replaces {@link io.smallrye.metrics.jaxrs.JaxRsMetricsServletFilter}, which looks the metrics up with
 * {@link MetricRegistry#getTimer(MetricID)} and {@link MetricRegistry#getCounter(MetricID)} and updates
 * the returned instance. SmallRye adds a timer or counter to the registry before it initializes it, so
 * these lookups can return a metric another request is still registering. Concurrent first requests of a
 * resource method then fail with a {@link NullPointerException} once the response is already committed,
 * and the container drops the kept-alive connection without telling the client, which fails the next
 * request it sends on that connection.
 * <p>
 * {@link MetricRegistry#timer(Metadata, org.eclipse.microprofile.metrics.Tag...)} and
 * {@link MetricRegistry#counter(Metadata, org.eclipse.microprofile.metrics.Tag...)} register the metric
 * if needed and always return it initialized, so only the metrics they return are used and kept.
 */
public class JaxRsMetricsServletFilter implements Filter {

    private static final String METRIC_ID = "smallrye.metrics.jaxrs.metricID";
    private static final String SUCCESSFUL = "smallrye.metrics.jaxrs.successful";
    private static final String FAILED_REQUESTS = "REST.request.unmappedException.total";

    /**
     * Registering a metric takes a lock of the registry, so the registered metrics are kept per resource method
     * and requests only update them.
     */
    private final ConcurrentMap<MetricID, RestMetrics> metrics = new ConcurrentHashMap<>();

    @Override
    public void doFilter(final ServletRequest request, final ServletResponse response, final FilterChain chain)
            throws IOException, ServletException {
        final long start = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            final MetricID metricID = (MetricID) request.getAttribute(METRIC_ID);
            if (metricID != null) {
                if (request.isAsyncStarted()) {
                    // the response is not complete yet, update the metrics once it is
                    request.getAsyncContext().addListener(new UpdateMetricsListener(start, metricID));
                } else {
                    update(request, start, metricID);
                }
            }
        }
    }

    private void update(final ServletRequest request, final long start, final MetricID metricID) {
        final long duration = System.nanoTime() - start;
        final RestMetrics restMetrics = metrics.computeIfAbsent(metricID, RestMetrics::new);
        if (request.getAttribute(SUCCESSFUL) != null) {
            restMetrics.timer.update(Duration.ofNanos(duration));
        } else {
            restMetrics.failures.inc();
        }
    }

    /**
     * The metrics of one resource method, as returned by the registering methods of the registry.
     */
    private final class RestMetrics {

        private final Timer timer;
        private final Counter failures;

        private RestMetrics(final MetricID metricID) {
            final MetricRegistry registry = SharedMetricRegistries.getOrCreate(MetricRegistry.BASE_SCOPE);

            // both metrics are registered whatever the outcome, as the SmallRye filter does
            timer = registry.timer(Metadata.builder()
                    .withName(metricID.getName())
                    .withDescription("The number of invocations and total response time of this RESTful " +
                            "resource method since the start of the server.")
                    .withUnit(MetricUnits.NANOSECONDS)
                    .build(), metricID.getTagsAsArray());
            failures = registry.counter(Metadata.builder()
                    .withName(FAILED_REQUESTS)
                    .withDescription("The total number of unmapped exceptions that occurred from this RESTful " +
                            "resource method since the start of the server.")
                    .build(), metricID.getTagsAsArray());
        }
    }

    private final class UpdateMetricsListener implements AsyncListener {

        private final long start;
        private final MetricID metricID;

        private UpdateMetricsListener(final long start, final MetricID metricID) {
            this.start = start;
            this.metricID = metricID;
        }

        @Override
        public void onComplete(final AsyncEvent event) {
            update(event.getSuppliedRequest(), start, metricID);
        }

        @Override
        public void onTimeout(final AsyncEvent event) {
            // the request completes or fails afterwards, the metrics are updated then
        }

        @Override
        public void onError(final AsyncEvent event) {
            update(event.getSuppliedRequest(), start, metricID);
        }

        @Override
        public void onStartAsync(final AsyncEvent event) {
            // listeners are dropped when the request goes async again
            event.getAsyncContext().addListener(this);
        }
    }
}
