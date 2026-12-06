package com.devpulse.backend.issue.attachment.service;

import com.devpulse.backend.issue.attachment.config.AttachmentProperties;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * Validates uploaded attachment files (size, filename, extension, MIME allowlist, magic bytes/structure)
 * and stages them to a temporary file while streaming SHA-256 calculation.
 */
@Service
public class AttachmentValidationService {

    private static final String PDF = "application/pdf";
    private static final String PNG = "image/png";
    private static final String JPEG = "image/jpeg";
    private static final String WEBP = "image/webp";
    private static final String TEXT_PLAIN = "text/plain";
    private static final String TEXT_CSV = "text/csv";
    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private static final Set<String> DANGEROUS_EXTENSIONS = Set.of(
            "exe", "bat", "cmd", "sh", "bash", "zsh", "ps1", "js", "mjs", "cjs", "ts",
            "html", "htm", "xhtml", "svg", "xml", "php", "jsp", "jspx", "asp", "aspx",
            "jar", "war", "ear", "class", "dll", "so", "dylib", "msi", "com", "vbs",
            "vbe", "scr", "pif", "cpl", "hta", "py", "rb", "pl"
    );

    private static final Set<String> TEXT_ALLOWED_EXTENSIONS = Set.of("txt", "log", "md", "csv");

    private final AttachmentProperties properties;

    public AttachmentValidationService(AttachmentProperties properties) {
        this.properties = properties;
    }

    public ValidatedAttachment validateAndStage(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() <= 0) {
            throw new InvalidAttachmentException("Attachment file must not be empty");
        }
        if (file.getSize() > properties.getMaxFileSizeBytes()) {
            throw new InvalidAttachmentException(
                    "Attachment exceeds maximum allowed size of " + properties.getMaxFileSizeBytes() + " bytes"
            );
        }

        String sanitizedFilename = validateAndSanitizeFilename(file.getOriginalFilename());
        String extension = extractExtension(sanitizedFilename);
        if (extension != null && DANGEROUS_EXTENSIONS.contains(extension)) {
            throw new InvalidAttachmentException("File extension is not allowed");
        }

        String contentType = normalizeContentType(file.getContentType());
        if (!isAllowedContentType(contentType)) {
            throw new InvalidAttachmentException("Unsupported or disallowed file content type");
        }

        Path tempFile = null;
        try {
            tempFile = Files.createTempFile("devpulse-attachment-", ".tmp");
            StagedFile staged = streamToTempAndHash(file, tempFile, properties.getMaxFileSizeBytes());
            verifyFileSignature(tempFile, contentType, extension);
            return new ValidatedAttachment(
                    tempFile,
                    sanitizedFilename,
                    contentType,
                    staged.size(),
                    staged.sha256Hex()
            );
        } catch (InvalidAttachmentException ex) {
            deleteQuietly(tempFile);
            throw ex;
        } catch (IOException ex) {
            deleteQuietly(tempFile);
            throw new AttachmentStorageException("Failed to process uploaded attachment", ex);
        }
    }

    private String validateAndSanitizeFilename(String rawFilename) {
        if (rawFilename == null || rawFilename.isBlank()) {
            throw new InvalidAttachmentException("Attachment filename must not be blank");
        }
        if (rawFilename.length() > 255) {
            throw new InvalidAttachmentException("Attachment filename must not exceed 255 characters");
        }
        if (rawFilename.contains("..")
                || rawFilename.contains("/")
                || rawFilename.contains("\\")
                || rawFilename.indexOf('\0') >= 0) {
            throw new InvalidAttachmentException("Invalid attachment filename");
        }

        String sanitized = rawFilename.replaceAll("[\\p{Cntrl}]", "").trim();
        if (sanitized.isEmpty() || sanitized.length() > 255) {
            throw new InvalidAttachmentException("Invalid attachment filename");
        }
        return sanitized;
    }

    private String extractExtension(String filename) {
        int lastDot = filename.lastIndexOf('.');
        if (lastDot < 0 || lastDot == filename.length() - 1) {
            return null;
        }
        return filename.substring(lastDot + 1).toLowerCase(Locale.ROOT);
    }

    private String normalizeContentType(String rawContentType) {
        if (rawContentType == null || rawContentType.isBlank()) {
            throw new InvalidAttachmentException("Content-Type header is required");
        }
        String base = rawContentType.split(";")[0].trim().toLowerCase(Locale.ROOT);
        if (base.isEmpty()) {
            throw new InvalidAttachmentException("Content-Type header is required");
        }
        return base;
    }

    private boolean isAllowedContentType(String contentType) {
        return properties.getAllowedContentTypes().stream()
                .map(type -> type.trim().toLowerCase(Locale.ROOT))
                .anyMatch(contentType::equals);
    }

    private StagedFile streamToTempAndHash(MultipartFile file, Path tempFile, long maxBytes) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }

        long totalBytes = 0;
        byte[] buffer = new byte[8192];
        try (InputStream in = file.getInputStream();
             OutputStream out = Files.newOutputStream(tempFile)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                totalBytes += read;
                if (totalBytes > maxBytes) {
                    throw new InvalidAttachmentException(
                            "Attachment exceeds maximum allowed size of " + maxBytes + " bytes"
                    );
                }
                digest.update(buffer, 0, read);
                out.write(buffer, 0, read);
            }
        }

        if (totalBytes <= 0) {
            throw new InvalidAttachmentException("Attachment file must not be empty");
        }

        String sha256Hex = HexFormat.of().formatHex(digest.digest());
        return new StagedFile(totalBytes, sha256Hex);
    }

    private void verifyFileSignature(Path tempFile, String contentType, String extension) throws IOException {
        byte[] header = readHeaderBytes(tempFile, 16);

        switch (contentType) {
            case PDF -> {
                if (!startsWith(header, new byte[]{0x25, 0x50, 0x44, 0x46, 0x2D})) { // %PDF-
                    throw new InvalidAttachmentException("File content does not match PDF signature");
                }
            }
            case PNG -> {
                if (!startsWith(header, new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A})) {
                    throw new InvalidAttachmentException("File content does not match PNG signature");
                }
            }
            case JPEG -> {
                if (!startsWith(header, new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF})) {
                    throw new InvalidAttachmentException("File content does not match JPEG signature");
                }
            }
            case WEBP -> {
                if (header.length < 12
                        || !startsWith(header, new byte[]{0x52, 0x49, 0x46, 0x46}) // RIFF
                        || header[8] != 0x57 || header[9] != 0x45 || header[10] != 0x42 || header[11] != 0x50) { // WEBP
                    throw new InvalidAttachmentException("File content does not match WebP signature");
                }
            }
            case DOCX -> {
                if (!"docx".equals(extension)) {
                    throw new InvalidAttachmentException("DOCX content type requires .docx file extension");
                }
                verifyOoxmlPackage(tempFile, "word/", "DOCX");
            }
            case XLSX -> {
                if (!"xlsx".equals(extension)) {
                    throw new InvalidAttachmentException("XLSX content type requires .xlsx file extension");
                }
                verifyOoxmlPackage(tempFile, "xl/", "XLSX");
            }
            case TEXT_PLAIN, TEXT_CSV -> {
                if (extension != null && !TEXT_ALLOWED_EXTENSIONS.contains(extension)) {
                    throw new InvalidAttachmentException("Text file extension is not allowed for " + contentType);
                }
                if (TEXT_CSV.equals(contentType) && extension != null && !"csv".equals(extension) && !"txt".equals(extension)) {
                    throw new InvalidAttachmentException("CSV content type requires .csv or .txt extension");
                }
                verifySafeUtf8Text(tempFile);
            }
            default -> throw new InvalidAttachmentException("Unsupported file content type");
        }
    }

    private void verifyOoxmlPackage(Path tempFile, String requiredPrefix, String label) throws IOException {
        byte[] header = readHeaderBytes(tempFile, 4);
        if (!startsWith(header, new byte[]{0x50, 0x4B, 0x03, 0x04})) {
            throw new InvalidAttachmentException("File content does not match " + label + " signature");
        }

        boolean hasContentTypes = false;
        boolean hasRequiredDir = false;
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(Files.newInputStream(tempFile)))) {
            ZipEntry entry;
            int entriesChecked = 0;
            while ((entry = zis.getNextEntry()) != null) {
                entriesChecked++;
                if (entriesChecked > 5000) {
                    throw new InvalidAttachmentException("Archive contains too many entries");
                }
                String name = entry.getName();
                if ("[Content_Types].xml".equals(name)) {
                    hasContentTypes = true;
                }
                if (name.startsWith(requiredPrefix)) {
                    hasRequiredDir = true;
                }
                if (hasContentTypes && hasRequiredDir) {
                    return;
                }
            }
        } catch (IOException ex) {
            throw new InvalidAttachmentException("Invalid " + label + " archive structure");
        }

        if (!hasContentTypes || !hasRequiredDir) {
            throw new InvalidAttachmentException("File content does not match " + label + " structure");
        }
    }

    private void verifySafeUtf8Text(Path tempFile) throws IOException {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);

        byte[] allBytes = Files.readAllBytes(tempFile);
        CharBuffer decoded;
        try {
            decoded = decoder.decode(ByteBuffer.wrap(allBytes));
        } catch (CharacterCodingException ex) {
            throw new InvalidAttachmentException("Text file must be valid UTF-8 without binary data");
        }

        StringBuilder prefix = new StringBuilder();
        for (int i = 0; i < decoded.length(); i++) {
            char c = decoded.charAt(i);
            if (c == '\0' || (c < 0x20 && c != '\t' && c != '\n' && c != '\r')) {
                throw new InvalidAttachmentException("Text file contains disallowed binary or control characters");
            }
            if (prefix.length() < 512 && !Character.isWhitespace(c)) {
                prefix.append(Character.toLowerCase(c));
            }
        }

        String leading = prefix.toString();
        if (leading.startsWith("<svg")
                || leading.startsWith("<html")
                || leading.startsWith("<!doctypehtml")
                || leading.startsWith("<?xml")
                || leading.startsWith("<script")) {
            throw new InvalidAttachmentException("HTML, SVG, XML, and script payloads are not allowed");
        }
    }

    private byte[] readHeaderBytes(Path tempFile, int length) throws IOException {
        try (InputStream in = Files.newInputStream(tempFile)) {
            return in.readNBytes(length);
        }
    }

    private boolean startsWith(byte[] actual, byte[] expected) {
        if (actual.length < expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if (actual[i] != expected[i]) {
                return false;
            }
        }
        return true;
    }

    private static void deleteQuietly(Path path) {
        if (path != null) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException ignored) {
            }
        }
    }

    private record StagedFile(long size, String sha256Hex) {
    }

    /**
     * Validated attachment staged in a temporary file. Must be closed after upload to release temp storage.
     */
    public static final class ValidatedAttachment implements AutoCloseable {

        private final Path tempFile;
        private final String originalFilename;
        private final String contentType;
        private final long fileSize;
        private final String checksumSha256;

        public ValidatedAttachment(
                Path tempFile,
                String originalFilename,
                String contentType,
                long fileSize,
                String checksumSha256
        ) {
            this.tempFile = tempFile;
            this.originalFilename = originalFilename;
            this.contentType = contentType;
            this.fileSize = fileSize;
            this.checksumSha256 = checksumSha256;
        }

        public Path getTempFile() {
            return tempFile;
        }

        public String getOriginalFilename() {
            return originalFilename;
        }

        public String getContentType() {
            return contentType;
        }

        public long getFileSize() {
            return fileSize;
        }

        public String getChecksumSha256() {
            return checksumSha256;
        }

        public InputStream openStream() throws IOException {
            return Files.newInputStream(tempFile);
        }

        @Override
        public void close() {
            deleteQuietly(tempFile);
        }
    }
}
