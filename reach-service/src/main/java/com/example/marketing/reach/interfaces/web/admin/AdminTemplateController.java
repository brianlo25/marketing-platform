package com.example.marketing.reach.interfaces.web.admin;

import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.api.PageQuery;
import com.example.marketing.common.api.PageResult;
import com.example.marketing.common.security.AdminPrincipal;
import com.example.marketing.common.security.RequireRole;
import com.example.marketing.common.security.Role;
import com.example.marketing.reach.application.TemplateService;
import com.example.marketing.reach.domain.template.Channel;
import com.example.marketing.reach.interfaces.dto.ReachDtoMapper;
import com.example.marketing.reach.interfaces.dto.ReachDtos.PreviewRequest;
import com.example.marketing.reach.interfaces.dto.ReachDtos.PreviewResponse;
import com.example.marketing.reach.interfaces.dto.ReachDtos.TemplateRequest;
import com.example.marketing.reach.interfaces.dto.ReachDtos.TemplateResponse;
import com.example.marketing.reach.interfaces.dto.ReachDtos.TemplateUpdateRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Message templates (docs/design/03-api.md section 3.1).
 */
@Tag(name = "Admin: message templates")
@RestController
@RequestMapping("/api/v1/admin/templates")
@RequireRole(Role.OPERATOR)
public class AdminTemplateController {

    private final TemplateService templates;
    private final ReachDtoMapper mapper;

    public AdminTemplateController(TemplateService templates, ReachDtoMapper mapper) {
        this.templates = templates;
        this.mapper = mapper;
    }

    @Operation(summary = "Create a template", description = "{{variable}} names: ^[a-zA-Z][a-zA-Z0-9_]{0,31}$; "
            + "length limits per channel (PRD 6.18). 30002 / 30003 / 30005 on errors.")
    @PostMapping
    public ApiResponse<TemplateResponse> create(AdminPrincipal admin, @Valid @RequestBody TemplateRequest request) {
        return ApiResponse.ok(mapper.toResponse(templates.create(admin, request.name(), request.channel(),
                request.title(), request.content(), request.link())));
    }

    @Operation(summary = "Replace a template", description = "30004 while an in-progress task uses it.")
    @PutMapping("/{id}")
    public ApiResponse<TemplateResponse> update(AdminPrincipal admin, @PathVariable long id,
                                                @Valid @RequestBody TemplateUpdateRequest request) {
        return ApiResponse.ok(mapper.toResponse(templates.update(admin, id, request.version(), request.name(),
                request.title(), request.content(), request.link(), request.status())));
    }

    @GetMapping("/{id}")
    public ApiResponse<TemplateResponse> get(@PathVariable long id) {
        return ApiResponse.ok(mapper.toResponse(templates.get(id)));
    }

    @GetMapping
    public ApiResponse<PageResult<TemplateResponse>> search(@RequestParam(required = false) Channel channel,
                                                           @RequestParam(required = false) String keyword,
                                                           @RequestParam(required = false) Integer page,
                                                           @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(templates.search(channel, keyword, PageQuery.of(page, size)).map(mapper::toResponse));
    }

    @Operation(summary = "Delete a template (soft)", description = "30004 while an in-progress task uses it.")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(AdminPrincipal admin, @PathVariable long id) {
        templates.delete(admin, id);
        return ApiResponse.ok(null);
    }

    @Operation(summary = "Preview with sample variables")
    @PostMapping("/{id}/preview")
    public ApiResponse<PreviewResponse> preview(@PathVariable long id, @RequestBody(required = false)
                                                PreviewRequest request) {
        TemplateService.Preview preview = templates.preview(id, request == null ? null : request.variables());
        return ApiResponse.ok(new PreviewResponse(preview.title(), preview.content(), preview.link(),
                preview.missingVariables()));
    }
}
