package com.radar;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class ResumeDocx {
    private static final Set<String> HEADINGS = Set.of("HABILIDADES DETECTADAS", "HOJA DE VIDA",
            "PERFIL PROFESIONAL", "HABILIDADES", "FUNCIONES DESTACADAS", "LOGROS DESTACADOS",
            "EXPERIENCIA PROFESIONAL", "EDUCACIÓN", "CERTIFICACIONES");

    private ResumeDocx() {}

    static byte[] write(String draft) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var archive = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            entry(archive, "[Content_Types].xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                      <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                      <Default Extension="xml" ContentType="application/xml"/>
                      <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
                    </Types>
                    """);
            entry(archive, "_rels/.rels", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
                    </Relationships>
                    """);
            var document = new StringBuilder("""
                    <?xml version="1.0" encoding="UTF-8"?>
                    <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
                    """);
            draft.lines().forEach(line -> {
                document.append("<w:p><w:r>");
                if (HEADINGS.contains(line)) document.append("<w:rPr><w:b/></w:rPr>");
                document.append("<w:t xml:space=\"preserve\">")
                        .append(xmlText(line).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))
                        .append("</w:t></w:r></w:p>");
            });
            document.append("</w:body></w:document>");
            entry(archive, "word/document.xml", document.toString());
        }
        return bytes.toByteArray();
    }

    private static String xmlText(String source) {
        return source.codePoints().filter(cp -> cp == 9 || (cp >= 32 && cp <= 0xD7FF)
                        || (cp >= 0xE000 && cp <= 0xFFFD) || (cp >= 0x10000 && cp <= 0x10FFFF))
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }

    private static void entry(ZipOutputStream archive, String name, String content) throws IOException {
        archive.putNextEntry(new ZipEntry(name));
        archive.write(content.getBytes(StandardCharsets.UTF_8));
        archive.closeEntry();
    }
}
