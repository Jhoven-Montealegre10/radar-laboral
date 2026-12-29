package com.radar;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

final class Resume {
    private static final List<String> SKILLS = List.of("Java", "Spring Boot", "PostgreSQL", "Angular",
            "TypeScript", "JavaScript", "React", "Python", "Go", "C#", ".NET", "Node.js", "SQL", "Docker",
            "Kubernetes", "AWS", "Azure", "GCP", "Terraform", "CI/CD", "APIs REST", "Microservicios",
            "Arquitectura", "Liderazgo", "Scrum", "Git", "Linux", "Redis", "MongoDB", "Kafka",
            "AutoCAD", "Civil 3D", "Revit", "BIM", "ETABS", "SAP2000", "Topografía", "Geotecnia", "Supervisión de obra",
            "SEO", "SEM", "Google Ads", "Google Analytics", "Email Marketing", "Marketing de contenidos");

    private static final List<String> ROLES = List.of("Tech Lead", "Líder técnico", "CTO",
            "Director de tecnología", "Engineering Manager", "Arquitecto de software",
            "Software Architect", "Backend Developer", "Desarrollador backend", "Full Stack",
            "Frontend Developer", "Desarrollador frontend", "Software Engineer", "Ingeniero de software",
            "Data Engineer", "DevOps Engineer", "Platform Engineer", "QA Engineer", "Product Manager",
            "Ingeniero civil", "Ingeniera civil", "Ingeniero estructural", "Residente de obra", "Civil Engineer",
            "Marketing Digital", "Marketing Manager", "Digital Marketing Specialist", "Especialista en marketing", "Growth Marketing");

    record Analysis(List<String> skills, List<String> roles) {}

    private Resume() {}

    static Analysis analyze(MultipartFile file) throws IOException {
        return analyzeText(extract(file));
    }

    static String extract(MultipartFile file) throws IOException {
        String name = filename(file).toLowerCase(Locale.ROOT);
        if (file.isEmpty() || file.getSize() > 5L * 1024 * 1024) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El archivo está vacío o supera 5 MB.");
        }
        byte[] bytes = file.getBytes();
        String content;
        if (name.endsWith(".pdf")) {
            if (!validPdfHeader(bytes)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El contenido no corresponde a un PDF.");
            }
            try (var document = Loader.loadPDF(bytes)) {
                var extractor = new PDFTextStripper();
                extractor.setEndPage(30);
                var output = new LimitedText();
                extractor.writeText(document, output);
                content = output.value.toString();
            } catch (IOException exception) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El PDF no se puede leer.");
            }
        } else if (name.endsWith(".txt")) {
            try {
                content = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
            } catch (java.nio.charset.CharacterCodingException exception) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Usa un archivo TXT codificado en UTF-8.");
            }
            if (content.codePoints().anyMatch(code -> Character.isISOControl(code)
                    && code != '\t' && code != '\n' && code != '\r')) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El contenido no corresponde a un TXT.");
            }
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Sube un PDF con texto o un TXT.");
        }
        if (content.length() > 250_000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La hoja de vida contiene demasiado texto.");
        }
        if (content.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El archivo no contiene texto legible.");
        }
        return content;
    }

    static boolean validPdfHeader(byte[] bytes) {
        byte[] header = "%PDF-".getBytes(StandardCharsets.US_ASCII);
        return bytes.length >= header.length
                && java.util.Arrays.equals(bytes, 0, header.length, header, 0, header.length);
    }

    private static final class LimitedText extends java.io.Writer {
        private final StringBuilder value = new StringBuilder();

        @Override public void write(char[] text, int offset, int length) throws IOException {
            if (length > 250_000 - value.length()) throw new IOException("Texto demasiado extenso.");
            value.append(text, offset, length);
        }
        @Override public void flush() {}
        @Override public void close() {}
    }

    static Analysis analyzeText(String content) {
        var skills = SKILLS.stream().filter(skill -> contains(content, skill)).toList();
        var roles = ROLES.stream().filter(role -> contains(content, role)).toList();
        return new Analysis(skills, roles);
    }

    static String filename(MultipartFile file) {
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().replace('\\', '/');
        String basename = name.substring(name.lastIndexOf('/') + 1);
        return basename.length() > 255 ? basename.substring(basename.length() - 255) : basename;
    }

    static List<String> split(String value) {
        return Arrays.stream(value.split(",")).map(String::strip).filter(s -> !s.isEmpty()).distinct().toList();
    }

    static boolean contains(String text, String term) {
        return Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(normalize(term)) + "(?![\\p{L}\\p{N}])")
                .matcher(normalize(text)).find();
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
    }
}
