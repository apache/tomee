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
package org.apache.tomee.embedded;

import org.apache.openejb.loader.IO;
import org.apache.openejb.loader.JarLocation;
import org.apache.openejb.util.NetworkUtil;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.File;
import java.io.StringReader;
import java.io.StringWriter;
import java.net.URL;
import java.util.Collections;

import static org.junit.Assert.assertEquals;

/**
 * JSTL and its relocated copy of Xalan in taglibs-shade.
 */
public class TaglibsShadeTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void xmlOutput() throws Exception {
        assertEquals("<r>2</r>", transform("<xsl:output method='xml' omit-xml-declaration='yes'/>", "<r><xsl:value-of select='count(//i)'/></r>"));
    }

    @Test
    public void htmlOutput() throws Exception {
        assertEquals("<p>&eacute;<br></p>", transform("<xsl:output method='html' indent='no'/>", "<p>&#233;<br/></p>"));
    }

    @Test
    public void textOutput() throws Exception {
        assertEquals("a & b", transform("<xsl:output method='text'/>", "a &amp; b"));
    }

    @Test
    public void unknownOutput() throws Exception {
        assertEquals("<?xml version=\"1.0\" encoding=\"UTF-8\"?><r/>", transform("", "<r/>"));
    }

    @Test
    public void xmlTags() throws Exception {
        IO.copy(IO.read("<%@ taglib prefix=\"x\" uri=\"http://java.sun.com/jsp/jstl/xml\" %>"
                + "<x:parse var=\"doc\"><a><i>1</i><i>2</i></a></x:parse>"
                + "<x:forEach select=\"$doc/a/i\" var=\"n\"><x:out select=\"$n\"/>,</x:forEach>"
                + "<x:if select=\"count($doc//i) = 2\">two</x:if>"), new File(folder.getRoot(), "xml.jsp"));

        try (final Container container = new Container(new Configuration().http(NetworkUtil.getNextAvailablePort()))
                .deployPathsAsWebapp(null, Collections.singletonList(JarLocation.jarLocation(TaglibsShadeTest.class).toURI().toURL()), folder.getRoot())) {
            assertEquals("1,2,two", IO.slurp(new URL("http://localhost:" + container.getConfiguration().getHttpPort() + "/xml.jsp")).trim());
        }
    }

    private static String transform(final String output, final String body) throws Exception {
        final TransformerFactory factory = TransformerFactory.newInstance(
                "openejb.shade.org.apache.xalan.processor.TransformerFactoryImpl", TaglibsShadeTest.class.getClassLoader());
        final Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(
                "<xsl:stylesheet version='1.0' xmlns:xsl='http://www.w3.org/1999/XSL/Transform'>" + output
                        + "<xsl:template match='/'>" + body + "</xsl:template></xsl:stylesheet>")));
        final StringWriter writer = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<a><i/><i/></a>")), new StreamResult(writer));
        return writer.toString();
    }
}
