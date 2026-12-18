package io.metersphere.agent.controller;

import io.metersphere.agent.service.PersonalHandoffService;
import io.metersphere.sdk.constants.PermissionConstants;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/ai/execution/handoff")
@RequiredArgsConstructor
public class PersonalHandoffController {
    private final PersonalHandoffService service;

    @GetMapping
    @RequiresPermissions(PermissionConstants.AI_EXECUTION_READ)
    public List<PersonalHandoffService.Item> list(@RequestParam String projectId) {
        return service.list(projectId);
    }

    @PostMapping("/issue")
    @RequiresPermissions(PermissionConstants.AI_EXECUTION_RUN)
    public Map<String,String> issue(@Valid @RequestBody PersonalHandoffService.Issue request) {
        return Map.of("reference", service.issue(request));
    }

    @PostMapping("/cancel")
    @RequiresPermissions(PermissionConstants.AI_EXECUTION_RUN)
    public boolean cancel(@Valid @RequestBody PersonalHandoffService.Cancel request) {
        return service.cancel(request);
    }
}
