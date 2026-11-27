package com.example.marketing.reach.application;

import com.example.marketing.common.api.PageQuery;
import com.example.marketing.common.api.PageResult;
import com.example.marketing.common.audit.AuditLogWriter;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.security.AdminPrincipal;
import com.example.marketing.reach.domain.ReachErrorCode;
import com.example.marketing.reach.domain.task.TaskRepository;
import com.example.marketing.reach.domain.template.Channel;
import com.example.marketing.reach.domain.template.MessageTemplate;
import com.example.marketing.reach.domain.template.MessageVariables;
import com.example.marketing.reach.domain.template.TemplateRepository;
import com.example.marketing.reach.domain.template.TemplateStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Message templates (PRD RCH-001, RCH-002). A template used by an in-progress task cannot change or be deleted
 * ({@code TEMPLATE_IN_USE}): the task renders it at dispatch time.
 */
@Service
public class TemplateService {

    static final String RESOURCE_TYPE = "MESSAGE_TEMPLATE";
    /** Message id shown in previews. */
    static final long PREVIEW_MESSAGE_ID = 0L;

    private final TemplateRepository templates;
    private final TaskRepository tasks;
    private final IdGenerator idGenerator;
    private final AuditLogWriter auditLog;
    private final TransactionTemplate tx;
    private final Clock clock;

    public TemplateService(TemplateRepository templates, TaskRepository tasks, IdGenerator idGenerator,
                           AuditLogWriter auditLog, TransactionTemplate tx, Clock clock) {
        this.templates = templates;
        this.tasks = tasks;
        this.idGenerator = idGenerator;
        this.auditLog = auditLog;
        this.tx = tx;
        this.clock = clock;
    }

    public MessageTemplate create(AdminPrincipal admin, String name, Channel channel, String title, String content,
                                  String link) {
        MessageTemplate template = MessageTemplate.create(idGenerator.nextId(), name, channel, title, content, link,
                admin.adminId(), now());
        tx.executeWithoutResult(status -> {
            templates.insert(template);
            auditLog.write(admin, "TEMPLATE_CREATE", RESOURCE_TYPE, template.getId().toString(),
                    Map.of("channel", channel.name()));
        });
        return get(template.getId());
    }

    public MessageTemplate update(AdminPrincipal admin, long id, int expectedVersion, String name, String title,
                                  String content, String link, TemplateStatus status) {
        MessageTemplate current = get(id);
        requireNotInUse(id);
        if (current.getVersion() != expectedVersion) {
            throw new BizException(CommonErrorCode.VERSION_CONFLICT);
        }
        MessageTemplate changed = current.change(name, title, content, link, status, now());
        tx.executeWithoutResult(s -> {
            if (!templates.update(changed, expectedVersion)) {
                throw new BizException(CommonErrorCode.VERSION_CONFLICT);
            }
            auditLog.write(admin, "TEMPLATE_UPDATE", RESOURCE_TYPE, Long.toString(id),
                    Map.of("status", changed.getStatus().name()));
        });
        return get(id);
    }

    public void delete(AdminPrincipal admin, long id) {
        MessageTemplate current = get(id);
        requireNotInUse(id);
        tx.executeWithoutResult(s -> {
            if (!templates.markDeleted(id, current.getVersion(), now())) {
                throw new BizException(CommonErrorCode.VERSION_CONFLICT);
            }
            auditLog.write(admin, "TEMPLATE_DELETE", RESOURCE_TYPE, Long.toString(id), Map.of());
        });
    }

    public MessageTemplate get(long id) {
        return templates.findById(id).orElseThrow(() -> new BizException(ReachErrorCode.TEMPLATE_NOT_FOUND));
    }

    public PageResult<MessageTemplate> search(Channel channel, String keyword, PageQuery page) {
        return templates.search(channel, keyword, page);
    }

    /**
     * Renders the template with sample values (PRD RCH-002); {@code nickname} and {@code link} may be part of
     * the sample.
     */
    public Preview preview(long id, Map<String, String> variables) {
        MessageTemplate template = get(id);
        Map<String, String> sample = variables == null ? Map.of() : variables;
        MessageVariables.Rendered rendered = MessageVariables.render(template, PREVIEW_MESSAGE_ID, sample, null,
                sample.get(MessageVariables.NICKNAME));
        return new Preview(rendered.title(), rendered.content(), rendered.link(), rendered.missing());
    }

    private void requireNotInUse(long id) {
        if (tasks.templateInUse(id)) {
            throw new BizException(ReachErrorCode.TEMPLATE_IN_USE);
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    public record Preview(String title, String content, String link, Set<String> missingVariables) {
    }
}
