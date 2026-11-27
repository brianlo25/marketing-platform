package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.reach.domain.execution.Execution;
import com.example.marketing.reach.domain.execution.Shard;
import com.example.marketing.reach.domain.message.ReachMessage;
import com.example.marketing.reach.domain.message.StatusCount;
import com.example.marketing.reach.domain.task.ReachTask;
import com.example.marketing.reach.domain.template.MessageTemplate;
import java.util.List;
import java.util.Map;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * PO ↔ domain conversion of reach-service.
 */
@Mapper
public abstract class ReachPersistenceConverter {

    @Autowired
    protected JsonColumns json;

    @Mapping(target = "variables", source = "variables", qualifiedByName = "readList")
    public abstract MessageTemplate toDomain(TemplatePO po);

    @Mapping(target = "variables", source = "variables", qualifiedByName = "writeList")
    public abstract TemplatePO toPO(MessageTemplate template);

    @Mapping(target = "params", source = "params", qualifiedByName = "readMap")
    public abstract ReachTask toDomain(TaskPO po);

    @Mapping(target = "params", source = "params", qualifiedByName = "writeMap")
    public abstract TaskPO toPO(ReachTask task);

    public abstract Execution toDomain(ExecutionPO po);

    public abstract ExecutionPO toPO(Execution execution);

    public abstract Shard toDomain(ShardPO po);

    public abstract ShardPO toPO(Shard shard);

    public abstract ReachMessage toDomain(MessagePO po);

    @Mapping(target = "statusRank", expression = "java(message.getStatus().rank())")
    public abstract MessagePO toPO(ReachMessage message);

    public abstract StatusCount toDomain(StatusCountPO po);

    @Named("readList")
    protected List<String> readList(String value) {
        return json.readList(value);
    }

    @Named("writeList")
    protected String writeList(List<String> value) {
        return json.writeList(value);
    }

    @Named("readMap")
    protected Map<String, String> readMap(String value) {
        return json.readMap(value);
    }

    @Named("writeMap")
    protected String writeMap(Map<String, String> value) {
        return json.writeMap(value);
    }
}
