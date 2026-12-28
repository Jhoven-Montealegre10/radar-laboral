package com.radar;

import static org.junit.jupiter.api.Assertions.*;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;

class ResumeDocxTest {
    @Test
    void writesReadableWordXmlWithEscapedCandidateText() throws Exception {
        byte[] report = ResumeDocx.write("Ángela & Juan <equipo>\nHABILIDADES\n- Java");
        try (var zip = new ZipInputStream(new ByteArrayInputStream(report))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (!entry.getName().equals("word/document.xml")) continue;
                byte[] xml = zip.readAllBytes();
                var parsed = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                        .parse(new ByteArrayInputStream(xml));
                assertTrue(parsed.getDocumentElement().getTextContent().contains("Ángela & Juan <equipo>"));
                assertTrue(new String(xml, StandardCharsets.UTF_8).contains("<w:b/>"));
                return;
            }
        }
        fail("Falta el documento de Word.");
    }
}
