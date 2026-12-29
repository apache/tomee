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
package org.apache.tomee.microprofile.opentelemetry;

import io.opentelemetry.api.baggage.Baggage;
import io.opentelemetry.api.baggage.BaggageBuilder;
import io.opentelemetry.api.baggage.propagation.W3CBaggagePropagator;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.TextMapGetter;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Checks the security fixes that deps/opentelemetry-api-shade backports to opentelemetry-api 1.32.0.
 */
public class OpenTelemetryApiPatchTest {

    private static final String TRACE_PARENT = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

    private static final TextMapGetter<Map<String, String>> GETTER = new TextMapGetter<>() {
        @Override
        public Iterable<String> keys(final Map<String, String> carrier) {
            return carrier.keySet();
        }

        @Override
        public String get(final Map<String, String> carrier, final String key) {
            return carrier.get(key);
        }
    };

    @Test
    public void baggageIsExtracted() {
        final Baggage baggage = extractBaggage("a=1,b=2;meta, c=x%20y");

        assertEquals(3, baggage.size());
        assertEquals("1", baggage.getEntryValue("a"));
        assertEquals("2", baggage.getEntryValue("b"));
        assertEquals("x y", baggage.getEntryValue("c"));
    }

    /**
     * CVE-2026-45292
     */
    @Test
    public void baggageEntriesAreLimitedOnExtract() {
        final String header = IntStream.range(0, 200).mapToObj(i -> "k" + i + "=v").collect(Collectors.joining(","));

        final Baggage baggage = extractBaggage(header);

        assertEquals(64, baggage.size());
        assertEquals("v", baggage.getEntryValue("k63"));
    }

    /**
     * CVE-2026-45292
     */
    @Test
    public void oversizedBaggageIsDroppedOnExtract() {
        assertEquals(1, extractBaggage("k=" + "v".repeat(8190)).size());
        assertTrue(extractBaggage("k=" + "v".repeat(8191)).isEmpty());
    }

    /**
     * CVE-2026-45292
     */
    @Test
    public void baggageIsLimitedOnInject() {
        final BaggageBuilder entries = Baggage.builder();
        IntStream.range(0, 200).forEach(i -> entries.put("k" + i, "v"));
        assertEquals(64, injectBaggage(entries.build()).split(",").length);

        final Baggage large = Baggage.builder().put("large", "v".repeat(9000)).put("small", "v").build();
        assertEquals("small=v", injectBaggage(large));
    }

    @Test
    public void traceStateIsExtracted() {
        final TraceState traceState = extractTraceState("foo=1 , \tbar=2");

        assertEquals(2, traceState.size());
        assertEquals("1", traceState.get("foo"));
        assertEquals("2", traceState.get("bar"));
    }

    @Test
    public void traceStateWithTooManyMembersIsDropped() {
        final String header = IntStream.range(0, 33).mapToObj(i -> "k" + i + "=v").collect(Collectors.joining(","));

        assertTrue(extractTraceState(header).isEmpty());
    }

    /**
     * CVE-2026-118259, the regular expression of 1.32.0 needs quadratic time for this header.
     */
    @Test(timeout = 10_000)
    public void whitespaceInTraceStateIsParsedInLinearTime() {
        extractTraceState("foo=1" + " ".repeat(1_000_000) + "x");
    }

    private static Baggage extractBaggage(final String header) {
        return Baggage.fromContext(
                W3CBaggagePropagator.getInstance().extract(Context.root(), Map.of("baggage", header), GETTER));
    }

    private static String injectBaggage(final Baggage baggage) {
        final Map<String, String> carrier = new HashMap<>();
        W3CBaggagePropagator.getInstance().inject(Context.root().with(baggage), carrier, Map::put);
        return carrier.get("baggage");
    }

    private static TraceState extractTraceState(final String header) {
        final Context context = W3CTraceContextPropagator.getInstance().extract(
                Context.root(), Map.of("traceparent", TRACE_PARENT, "tracestate", header), GETTER);
        return Span.fromContext(context).getSpanContext().getTraceState();
    }
}
