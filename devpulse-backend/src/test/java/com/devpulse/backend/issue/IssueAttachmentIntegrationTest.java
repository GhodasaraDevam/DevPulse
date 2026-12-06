package com.devpulse.backend.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.devpulse.backend.auth.entity.RefreshToken;
import com.devpulse.backend.auth.repository.RefreshTokenRepository;
import com.devpulse.backend.issue.activity.entity.IssueActivity;
import com.devpulse.backend.issue.activity.entity.IssueActivityType;
import com.devpulse.backend.issue.activity.repository.IssueActivityRepository;
import com.devpulse.backend.issue.attachment.entity.AttachmentStatus;
import com.devpulse.backend.issue.attachment.entity.IssueAttachment;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageException;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageService;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;

@SpringBootTest
@ActiveProfiles("dev")
class IssueAttachmentIntegrationTest {

    private static final String ADMIN_EMAIL = "att.admin@devpulse.local";
    private static final String MEMBER_EMAIL = "att.member@devpulse.local";
    private static final String OUTSIDER_EMAIL = "att.outsider@devpulse.local";
    private static final String PASSWORD = "StrongPassword123";

    private static final List<String> TEST_EMAILS = List.of(
            ADMIN_EMAIL,
            MEMBER_EMAIL,
            OUTSIDER_EMAIL
    );

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private IssueActivityRepository activityRepository;

    @MockitoSpyBean
    private IssueAttachmentRepository attachmentRepository;

    @MockitoSpyBean
    private AttachmentStorageService storageService;

    @MockitoSpyBean
    private S3Client s3Client;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
        reset(attachmentRepository, storageService, s3Client);
        cleanupTestData();
    }

    @AfterEach
    void tearDown() {
        reset(attachmentRepository, storageService, s3Client);
        cleanupTestData();
    }

    private void cleanupTestData() {
        List<User> testUsers = TEST_EMAILS.stream()
                .map(userRepository::findByEmailIgnoreCase)
                .flatMap(java.util.Optional::stream)
                .toList();

        if (testUsers.isEmpty()) {
            return;
        }

        List<UUID> testUserIds = testUsers.stream().map(User::getId).toList();

        List<IssueAttachment> testAttachments = attachmentRepository.findAll().stream()
                .filter(a -> testUserIds.contains(a.getUploadedBy().getId()))
                .toList();
        for (IssueAttachment attachment : testAttachments) {
            try {
                storageService.delete(attachment.getStorageKey());
            } catch (RuntimeException ignored) {
            }
        }

        List<Workspace> ownedWorkspaces = workspaceRepository.findAll().stream()
                .filter(w -> testUserIds.contains(w.getCreatedBy().getId()))
                .toList();
        workspaceRepository.deleteAll(ownedWorkspaces);

        List<RefreshToken> tokens = refreshTokenRepository.findAll().stream()
                .filter(t -> testUserIds.contains(t.getUser().getId()))
                .toList();
        refreshTokenRepository.deleteAll(tokens);

        userRepository.deleteAll(testUsers);
    }

    @Test
    void uploadListDownloadAndDeleteAttachmentsWithMinioAndPostgres() throws Exception {
        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String memberToken = registerAndGetToken("Member User", MEMBER_EMAIL);
        String outsiderToken = registerAndGetToken("Outsider User", OUTSIDER_EMAIL);

        User member = userRepository.findByEmailIgnoreCase(MEMBER_EMAIL).orElseThrow();

        String workspaceId = createWorkspace(adminToken, "Attachment Workspace", "att-ws");
        addWorkspaceMember(adminToken, workspaceId, MEMBER_EMAIL, "MEMBER");
        String projectId = createProject(adminToken, workspaceId, "Attachment Project", "ATT");
        String issueId = createIssue(adminToken, workspaceId, projectId, "Attachment Test Issue");
        String otherIssueId = createIssue(adminToken, workspaceId, projectId, "Other Issue");

        String otherWorkspaceId = createWorkspace(outsiderToken, "Outsider Workspace", "att-out-ws");
        String otherProjectId = createProject(outsiderToken, otherWorkspaceId, "Outsider Project", "OUT");

        String attachmentsUrl = "/api/v1/workspaces/" + workspaceId + "/projects/" + projectId
                + "/issues/" + issueId + "/attachments";

        // 1. Successful PDF upload
        byte[] pdfBytes = "%PDF-1.4\n1 0 obj\n<< /Type /Catalog >>\nendobj\n%%EOF\n".getBytes(StandardCharsets.UTF_8);
        String expectedPdfSha256 = sha256Hex(pdfBytes);
        MockMultipartFile pdfFile = new MockMultipartFile("file", "spec-doc.pdf", "application/pdf", pdfBytes);

        MvcResult pdfUpload = mockMvc.perform(multipart(attachmentsUrl)
                        .file(pdfFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.issueId").value(issueId))
                .andExpect(jsonPath("$.originalFilename").value("spec-doc.pdf"))
                .andExpect(jsonPath("$.contentType").value("application/pdf"))
                .andExpect(jsonPath("$.fileSize").value(pdfBytes.length))
                .andExpect(jsonPath("$.checksumSha256").value(expectedPdfSha256))
                .andExpect(jsonPath("$.uploadedBy.id").value(member.getId().toString()))
                .andExpect(jsonPath("$.uploadedBy.email").value(MEMBER_EMAIL))
                .andExpect(jsonPath("$.storageKey").doesNotExist())
                .andReturn();

        String pdfAttachmentId = extractJsonField(pdfUpload.getResponse().getContentAsString(), "id");

        // Verify PostgreSQL metadata, MinIO object existence, and ATTACHMENT_ADDED activity
        IssueAttachment pdfRecord = attachmentRepository.findById(UUID.fromString(pdfAttachmentId)).orElseThrow();
        assertThat(pdfRecord.getChecksumSha256()).isEqualTo(expectedPdfSha256);
        assertThat(pdfRecord.getUploadedBy().getId()).isEqualTo(member.getId());
        assertThat(storageService.exists(pdfRecord.getStorageKey())).isTrue();

        List<IssueActivity> activitiesAfterPdf = activityRepository.findAll().stream()
                .filter(a -> a.getIssue().getId().equals(UUID.fromString(issueId)))
                .toList();
        assertThat(activitiesAfterPdf).anyMatch(a ->
                a.getActivityType() == IssueActivityType.ATTACHMENT_ADDED
                        && pdfAttachmentId.equals(a.getMetadata().get("attachmentId"))
        );

        // 2. Successful PNG and JPEG uploads (with slight delay for deterministic newest-first ordering)
        Thread.sleep(15);
        byte[] pngBytes = new byte[]{
                (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52
        };
        MockMultipartFile pngFile = new MockMultipartFile("file", "screenshot.png", "image/png", pngBytes);
        MvcResult pngUpload = mockMvc.perform(multipart(attachmentsUrl)
                        .file(pngFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.contentType").value("image/png"))
                .andReturn();
        String pngAttachmentId = extractJsonField(pngUpload.getResponse().getContentAsString(), "id");

        Thread.sleep(15);
        byte[] jpegBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10, 0x4A, 0x46};
        MockMultipartFile jpegFile = new MockMultipartFile("file", "photo.jpg", "image/jpeg", jpegBytes);
        MvcResult jpegUpload = mockMvc.perform(multipart(attachmentsUrl)
                        .file(jpegFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.contentType").value("image/jpeg"))
                .andReturn();
        String jpegAttachmentId = extractJsonField(jpegUpload.getResponse().getContentAsString(), "id");

        // 13 & 14. List attachments with pagination and verify newest-first ordering
        mockMvc.perform(get(attachmentsUrl)
                        .param("page", "0")
                        .param("size", "2")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].id").value(jpegAttachmentId))
                .andExpect(jsonPath("$.content[1].id").value(pngAttachmentId))
                .andExpect(jsonPath("$.content[0].storageKey").doesNotExist());

        mockMvc.perform(get(attachmentsUrl)
                        .param("page", "1")
                        .param("size", "2")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").value(pdfAttachmentId));

        // 15, 16, 17, 18. Download attachment and verify bytes + headers
        MvcResult downloadResult = mockMvc.perform(get(attachmentsUrl + "/" + pdfAttachmentId + "/download")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/pdf"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                        org.hamcrest.Matchers.containsString("spec-doc.pdf")))
                .andReturn();
        assertThat(downloadResult.getResponse().getContentAsByteArray()).isEqualTo(pdfBytes);

        // 19, 20, 21. Reject non-member access, cross-workspace/project IDOR, and wrong issue attachment ID
        mockMvc.perform(get(attachmentsUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound());

        mockMvc.perform(get(attachmentsUrl + "/" + pdfAttachmentId + "/download")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/workspaces/" + workspaceId + "/projects/" + otherProjectId
                        + "/issues/" + issueId + "/attachments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/workspaces/" + workspaceId + "/projects/" + projectId
                        + "/issues/" + otherIssueId + "/attachments/" + pdfAttachmentId + "/download")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());

        // 23. Another workspace member (even ADMIN) cannot delete someone else's attachment
        mockMvc.perform(delete(attachmentsUrl + "/" + pdfAttachmentId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isForbidden());

        // 22, 24, 25, 26, 27. Uploader can delete own attachment; MinIO + metadata removed; activity recorded; issue intact
        mockMvc.perform(delete(attachmentsUrl + "/" + pdfAttachmentId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isNoContent());

        assertThat(storageService.exists(pdfRecord.getStorageKey())).isFalse();
        assertThat(attachmentRepository.findById(UUID.fromString(pdfAttachmentId))).isEmpty();
        assertThat(issueRepository.findById(UUID.fromString(issueId))).isPresent();

        List<IssueActivity> activitiesAfterDelete = activityRepository.findAll().stream()
                .filter(a -> a.getIssue().getId().equals(UUID.fromString(issueId)))
                .toList();
        assertThat(activitiesAfterDelete).anyMatch(a ->
                a.getActivityType() == IssueActivityType.ATTACHMENT_DELETED
                        && pdfAttachmentId.equals(a.getMetadata().get("attachmentId"))
        );
    }

    @Test
    void uploadValidationRejectsEmptyOversizedUnsupportedSpoofedAndInvalidFilenames() throws Exception {
        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String workspaceId = createWorkspace(adminToken, "Validation Workspace", "att-val-ws");
        String projectId = createProject(adminToken, workspaceId, "Validation Project", "VAL");
        String issueId = createIssue(adminToken, workspaceId, projectId, "Validation Issue");

        String attachmentsUrl = "/api/v1/workspaces/" + workspaceId + "/projects/" + projectId
                + "/issues/" + issueId + "/attachments";

        // 3. Reject empty file
        MockMultipartFile emptyFile = new MockMultipartFile("file", "empty.pdf", "application/pdf", new byte[0]);
        mockMvc.perform(multipart(attachmentsUrl)
                        .file(emptyFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest());

        // 4. Reject oversized file (> 10 MB)
        byte[] oversized = new byte[(10 * 1024 * 1024) + 1];
        oversized[0] = '%';
        oversized[1] = 'P';
        oversized[2] = 'D';
        oversized[3] = 'F';
        oversized[4] = '-';
        MockMultipartFile oversizedFile = new MockMultipartFile("file", "huge.pdf", "application/pdf", oversized);
        mockMvc.perform(multipart(attachmentsUrl)
                        .file(oversizedFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest());

        // 5. Reject unsupported / dangerous types (SVG, HTML, EXE)
        MockMultipartFile svgFile = new MockMultipartFile(
                "file", "icon.svg", "image/svg+xml", "<svg></svg>".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart(attachmentsUrl)
                        .file(svgFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest());

        MockMultipartFile htmlFile = new MockMultipartFile(
                "file", "page.html", "text/html", "<html></html>".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart(attachmentsUrl)
                        .file(htmlFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest());

        // 6. Reject spoofed MIME type / signature mismatch
        MockMultipartFile spoofedPdf = new MockMultipartFile(
                "file", "fake.pdf", "application/pdf", "MZ\u0090\u0000not-a-pdf".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart(attachmentsUrl)
                        .file(spoofedPdf)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest());

        MockMultipartFile spoofedSvgAsText = new MockMultipartFile(
                "file", "notes.txt", "text/plain", "  <svg onload=alert(1)>".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart(attachmentsUrl)
                        .file(spoofedSvgAsText)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest());

        // 7. Reject invalid filenames (blank, path traversal, >255 chars)
        byte[] validPdf = "%PDF-1.4\n%%EOF".getBytes(StandardCharsets.UTF_8);
        mockMvc.perform(multipart(attachmentsUrl)
                        .file(new MockMultipartFile("file", "   ", "application/pdf", validPdf))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest());

        mockMvc.perform(multipart(attachmentsUrl)
                        .file(new MockMultipartFile("file", "../secret.pdf", "application/pdf", validPdf))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest());

        mockMvc.perform(multipart(attachmentsUrl)
                        .file(new MockMultipartFile("file", "a".repeat(252) + ".pdf", "application/pdf", validPdf))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest());
    }

    @Test
    void failureHandlingForStorageErrorAndMetadataPersistenceCompensation() throws Exception {
        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String workspaceId = createWorkspace(adminToken, "Failure Workspace", "att-fail-ws");
        String projectId = createProject(adminToken, workspaceId, "Failure Project", "FAIL");
        String issueId = createIssue(adminToken, workspaceId, projectId, "Failure Issue");

        String attachmentsUrl = "/api/v1/workspaces/" + workspaceId + "/projects/" + projectId
                + "/issues/" + issueId + "/attachments";

        byte[] pdfBytes = "%PDF-1.4\n%%EOF\n".getBytes(StandardCharsets.UTF_8);

        // 30. Object storage failure does not create metadata or success activity
        doThrow(new AttachmentStorageException("Simulated MinIO outage"))
                .when(storageService).store(anyString(), any(), anyLong(), anyString());

        mockMvc.perform(multipart(attachmentsUrl)
                        .file(new MockMultipartFile("file", "doc.pdf", "application/pdf", pdfBytes))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isServiceUnavailable());

        assertThat(attachmentRepository.findAll()).isEmpty();
        assertThat(activityRepository.findAll().stream()
                .filter(a -> a.getIssue().getId().equals(UUID.fromString(issueId)))
                .filter(a -> a.getActivityType() == IssueActivityType.ATTACHMENT_ADDED))
                .isEmpty();

        reset(storageService);

        // 29. Metadata persistence failure triggers MinIO object cleanup compensation
        doThrow(new RuntimeException("Simulated DB failure"))
                .when(attachmentRepository).saveAndFlush(any(IssueAttachment.class));

        try {
            mockMvc.perform(multipart(attachmentsUrl)
                            .file(new MockMultipartFile("file", "doc.pdf", "application/pdf", pdfBytes))
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().is5xxServerError());
        } catch (Exception ignored) {
            // Unhandled RuntimeException from simulated DB failure propagates out of MockMvc
        }

        ArgumentCaptor<String> storedKeyCaptor = ArgumentCaptor.forClass(String.class);
        verify(storageService).store(storedKeyCaptor.capture(), any(), anyLong(), anyString());
        verify(storageService).delete(storedKeyCaptor.getValue());
        assertThat(storageService.exists(storedKeyCaptor.getValue())).isFalse();

        reset(attachmentRepository, storageService);

        // 28. Storage failure during delete does not falsely report successful deletion or remove metadata
        MvcResult uploadResult = mockMvc.perform(multipart(attachmentsUrl)
                        .file(new MockMultipartFile("file", "keep.pdf", "application/pdf", pdfBytes))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isCreated())
                .andReturn();
        String attachmentId = extractJsonField(uploadResult.getResponse().getContentAsString(), "id");
        IssueAttachment saved = attachmentRepository.findById(UUID.fromString(attachmentId)).orElseThrow();

        doThrow(new AttachmentStorageException("Simulated MinIO delete failure"))
                .when(storageService).delete(saved.getStorageKey());

        mockMvc.perform(delete(attachmentsUrl + "/" + attachmentId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isServiceUnavailable());

        assertThat(attachmentRepository.findById(UUID.fromString(attachmentId))).isPresent();
        assertThat(attachmentRepository.findById(UUID.fromString(attachmentId)).orElseThrow().getStatus())
                .isEqualTo(AttachmentStatus.ACTIVE);
        assertThat(storageService.exists(saved.getStorageKey())).isTrue();
        assertThat(activityRepository.findAll().stream()
                .filter(a -> a.getIssue().getId().equals(UUID.fromString(issueId)))
                .filter(a -> a.getActivityType() == IssueActivityType.ATTACHMENT_DELETED))
                .isEmpty();

        // MinIO deletion succeeds, but PostgreSQL finalization fails -> row stays PENDING_DELETION (not ACTIVE/visible)
        reset(attachmentRepository, storageService);
        doThrow(new RuntimeException("Simulated DB finalize failure"))
                .when(attachmentRepository).delete(any(IssueAttachment.class));

        try {
            mockMvc.perform(delete(attachmentsUrl + "/" + attachmentId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().is5xxServerError());
        } catch (Exception ignored) {
        }

        reset(attachmentRepository, storageService);
        IssueAttachment pendingRow = attachmentRepository.findById(UUID.fromString(attachmentId)).orElseThrow();
        assertThat(pendingRow.getStatus()).isEqualTo(AttachmentStatus.PENDING_DELETION);
        assertThat(storageService.exists(saved.getStorageKey())).isFalse();
        mockMvc.perform(get(attachmentsUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(get(attachmentsUrl + "/" + attachmentId + "/download")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
        assertThat(activityRepository.findAll().stream()
                .filter(a -> a.getIssue().getId().equals(UUID.fromString(issueId)))
                .filter(a -> a.getActivityType() == IssueActivityType.ATTACHMENT_DELETED))
                .isEmpty();

        // Upload compensation: when both DB save and compensating MinIO delete fail, original DB error is not hidden
        doThrow(new IllegalStateException("Original DB persistence failure"))
                .when(attachmentRepository).saveAndFlush(any(IssueAttachment.class));
        doThrow(new AttachmentStorageException("Compensating MinIO delete failure"))
                .when(storageService).delete(anyString());

        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() ->
                mockMvc.perform(multipart(attachmentsUrl)
                        .file(new MockMultipartFile("file", "double-fail.pdf", "application/pdf", pdfBytes))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
        );
        assertThat(thrown).hasRootCauseInstanceOf(IllegalStateException.class);
        assertThat(thrown.getCause()).hasMessageContaining("Original DB persistence failure");
    }

    @Test
    void actuatorHealthReportsMinioUpAndDownWithoutExposingSecrets() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.minio.status").value("UP"))
                .andExpect(jsonPath("$.components.minio.details.bucket").value("devpulse-attachments"))
                .andExpect(jsonPath("$.components.minio.details.endpoint").doesNotExist())
                .andExpect(jsonPath("$.components.minio.details.accessKey").doesNotExist())
                .andExpect(jsonPath("$.components.minio.details.secretKey").doesNotExist());

        doThrow(SdkClientException.create("Connection refused"))
                .when(s3Client).headBucket(any(HeadBucketRequest.class));

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DOWN"))
                .andExpect(jsonPath("$.components.minio.status").value("DOWN"))
                .andExpect(jsonPath("$.components.minio.details.bucket").value("devpulse-attachments"))
                .andExpect(jsonPath("$.components.minio.details.reason").value("Object storage unreachable"));
    }

    private String registerAndGetToken(String fullName, String email) throws Exception {
        String body = """
                {
                  "fullName": "%s",
                  "email": "%s",
                  "password": "%s"
                }
                """.formatted(fullName, email, PASSWORD);

        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();

        return extractJsonField(result.getResponse().getContentAsString(), "accessToken");
    }

    private String createWorkspace(String token, String name, String slug) throws Exception {
        String body = """
                {
                  "name": "%s",
                  "slug": "%s",
                  "description": "Test workspace"
                }
                """.formatted(name, slug);

        MvcResult result = mockMvc.perform(post("/api/v1/workspaces")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();

        return extractJsonField(result.getResponse().getContentAsString(), "id");
    }

    private void addWorkspaceMember(String token, String workspaceId, String email, String role) throws Exception {
        String body = """
                {
                  "email": "%s",
                  "role": "%s"
                }
                """.formatted(email, role);

        mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());
    }

    private String createProject(String token, String workspaceId, String name, String key) throws Exception {
        String body = """
                {
                  "name": "%s",
                  "projectKey": "%s",
                  "description": "Test project"
                }
                """.formatted(name, key);

        MvcResult result = mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();

        return extractJsonField(result.getResponse().getContentAsString(), "id");
    }

    private String createIssue(String token, String workspaceId, String projectId, String title) throws Exception {
        String body = """
                {
                  "title": "%s",
                  "description": "Issue description",
                  "issueType": "TASK",
                  "priority": "MEDIUM"
                }
                """.formatted(title);

        MvcResult result = mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/projects/" + projectId + "/issues")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();

        return extractJsonField(result.getResponse().getContentAsString(), "id");
    }

    private String extractJsonField(String json, String fieldName) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(fieldName) + "\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
        assertThat(matcher.find()).as("Field %s in JSON: %s", fieldName, json).isTrue();
        return matcher.group(1);
    }

    private String sha256Hex(byte[] data) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(data));
    }
}
