package io.metersphere.api.controller.debug;

import io.metersphere.api.service.ApiDebugChannelTickets;
import io.metersphere.system.utils.SessionUtils;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/debug/websocket")
public class ApiDebugWebSocketController {
    @Resource
    private ApiDebugChannelTickets tickets;

    public record TicketRequest(@NotBlank @Pattern(regexp = "[a-f0-9]{32}") String reportId) {
    }

    @PostMapping("/ticket")
    @RequiresAuthentication
    public ApiDebugChannelTickets.Ticket issue(@Valid @RequestBody TicketRequest ticketRequest,
                                                HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Pragma", "no-cache");
        try {
            return tickets.issue(ticketRequest.reportId(), SessionUtils.getUserId(),
                    SessionUtils.getCurrentProjectId(), SessionUtils.getSessionId(), request.getHeader("Origin"));
        } catch (ApiDebugChannelTickets.TicketException exception) {
            if (exception.status() == 429) {
                response.setHeader("Retry-After", "60");
            }
            throw exception;
        }
    }
}
