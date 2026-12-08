package io.metersphere.agent.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

@Data
public class AgentRunnerDTO {
    private String id;
    private String organizationId;
    private String name;
    private String runnerVersion;
    private String contractVersion;
    private String status;
    private String operatingSystem;
    private String runnerType;
    private String networkZone;
    private String browserCapabilities;
    private String browserTypes;
    private String environmentLabels;
    private String isolationMode;
    @JsonIgnore
    private String authTokenHash;
    private Integer maxConcurrency;
    private Integer activeCount;
    private Long lastHeartbeatTime;
    private Long createTime;
    private Long updateTime;
    private String createUser;
    private String updateUser;
}
