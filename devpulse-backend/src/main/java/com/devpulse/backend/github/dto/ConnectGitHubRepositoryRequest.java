package com.devpulse.backend.github.dto;

import com.devpulse.backend.github.validation.GitHubUrlValidator;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Validated request payload for connecting a GitHub repository to a DevPulse project.
 */
public record ConnectGitHubRepositoryRequest(
        @NotNull(message = "GitHub repository ID is required")
        @Positive(message = "GitHub repository ID must be positive")
        Long githubRepositoryId,

        @NotBlank(message = "Owner login is required")
        @Size(max = 255, message = "Owner login must not exceed 255 characters")
        String ownerLogin,

        @NotBlank(message = "Repository name is required")
        @Size(max = 255, message = "Repository name must not exceed 255 characters")
        String repositoryName,

        @NotBlank(message = "HTML URL is required")
        @Size(max = 1000, message = "HTML URL must not exceed 1000 characters")
        @Pattern(
                regexp = GitHubUrlValidator.REPOSITORY_URL_REGEX,
                message = "HTML URL must be a valid https://github.com/<owner>/<repo> URL"
        )
        String htmlUrl,

        @Size(max = 255, message = "Default branch must not exceed 255 characters")
        String defaultBranch,

        @Positive(message = "Installation ID must be positive")
        Long installationId
) {
    @AssertTrue(message = "HTML URL owner and repository name must match ownerLogin and repositoryName")
    public boolean isHtmlUrl() {
        if (htmlUrl == null || htmlUrl.isBlank()
                || ownerLogin == null || ownerLogin.isBlank()
                || repositoryName == null || repositoryName.isBlank()) {
            return true;
        }
        if (GitHubUrlValidator.parseRepositoryUrl(htmlUrl).isEmpty()) {
            return true;
        }
        return GitHubUrlValidator.isRepositoryUrlConsistent(htmlUrl, ownerLogin, repositoryName);
    }
}
