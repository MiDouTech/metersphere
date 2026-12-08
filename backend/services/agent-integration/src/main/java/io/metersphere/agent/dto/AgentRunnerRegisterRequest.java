package io.metersphere.agent.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class AgentRunnerRegisterRequest {
    @NotBlank
    private String name;
    @NotBlank
    private String runnerVersion;
    private String contractVersion = "v1";
    private String operatingSystem;
    private String browserCapabilities;
    private String browserTypes;
    private String environmentLabels;
    @NotBlank
    private String runnerType = "BROWSER";
    @Size(max = 64)
    private String networkZone;
    private String isolationMode = "UNDECLARED";
    @NotEmpty
    @Size(max = 100)
    private List<@NotBlank String> projectIds;
    @Size(max = 100)
    private List<@NotBlank String> credentialProjectIds;
    @Min(1)
    @Max(20)
    private Integer maxConcurrency = 1;
}
