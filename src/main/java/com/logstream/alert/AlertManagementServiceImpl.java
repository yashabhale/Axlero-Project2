package com.logstream.alert;

import com.logstream.alert.v1.AcknowledgeAlertRequest;
import com.logstream.alert.v1.AcknowledgeAlertResponse;
import com.logstream.alert.v1.AlertHistoryEntry;
import com.logstream.alert.v1.AlertManagementServiceGrpc;
import com.logstream.alert.v1.AlertRule;
import com.logstream.alert.v1.CreateAlertRuleRequest;
import com.logstream.alert.v1.CreateAlertRuleResponse;
import com.logstream.alert.v1.DeleteAlertRuleRequest;
import com.logstream.alert.v1.DeleteAlertRuleResponse;
import com.logstream.alert.v1.GetAlertHistoryRequest;
import com.logstream.alert.v1.GetAlertHistoryResponse;
import com.logstream.alert.v1.GetAlertRuleRequest;
import com.logstream.alert.v1.GetAlertRuleResponse;
import com.logstream.alert.v1.ListAlertRulesRequest;
import com.logstream.alert.v1.ListAlertRulesResponse;
import com.logstream.alert.v1.TriggerAlertRuleRequest;
import com.logstream.alert.v1.TriggerAlertRuleResponse;
import com.logstream.alert.v1.UpdateAlertRuleRequest;
import com.logstream.alert.v1.UpdateAlertRuleResponse;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * gRPC implementation of the AlertManagementService.
 */
public final class AlertManagementServiceImpl extends AlertManagementServiceGrpc.AlertManagementServiceImplBase {
    private static final Logger logger = LoggerFactory.getLogger(AlertManagementServiceImpl.class);

    private final AlertScheduler scheduler;

    public AlertManagementServiceImpl(AlertScheduler scheduler) {
        this.scheduler = scheduler;
    }

    @Override
    public void createAlertRule(CreateAlertRuleRequest request, StreamObserver<CreateAlertRuleResponse> responseObserver) {
        try {
            AlertRule protoRule = request.getRule();
            AlertRule rule = toDomain(protoRule.toBuilder()
                    .setId(protoRule.getId().isEmpty() ? UUID.randomUUID().toString() : protoRule.getId())
                    .setCreatedAtMs(System.currentTimeMillis())
                    .setUpdatedAtMs(System.currentTimeMillis())
                    .build());

            scheduler.addOrUpdateRule(rule);

            responseObserver.onNext(CreateAlertRuleResponse.newBuilder().setRule(toProto(rule)).build());
            responseObserver.onCompleted();
        } catch (IllegalArgumentException e) {
            responseObserver.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException());
        } catch (Exception e) {
            logger.error("Failed to create alert rule", e);
            responseObserver.onError(Status.INTERNAL.withDescription("Failed to create alert rule").asRuntimeException());
        }
    }

    @Override
    public void getAlertRule(GetAlertRuleRequest request, StreamObserver<GetAlertRuleResponse> responseObserver) {
        try {
            scheduler.getRuleRepository().findById(request.getId())
                    .map(this::toProto)
                    .ifPresentOrElse(
                            rule -> {
                                responseObserver.onNext(GetAlertRuleResponse.newBuilder().setRule(rule).build());
                                responseObserver.onCompleted();
                            },
                            () -> responseObserver.onError(Status.NOT_FOUND.withDescription("Alert rule not found").asRuntimeException())
                    );
        } catch (Exception e) {
            logger.error("Failed to get alert rule", e);
            responseObserver.onError(Status.INTERNAL.withDescription("Failed to get alert rule").asRuntimeException());
        }
    }

    @Override
    public void listAlertRules(ListAlertRulesRequest request, StreamObserver<ListAlertRulesResponse> responseObserver) {
        try {
            List<AlertRule> rules = request.getEnabledOnly()
                    ? scheduler.getRuleRepository().findEnabled()
                    : scheduler.getRuleRepository().findAll();

            List<AlertRule> protoRules = rules.stream().map(this::toProto).collect(Collectors.toList());
            responseObserver.onNext(ListAlertRulesResponse.newBuilder().addAllRules(protoRules).build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            logger.error("Failed to list alert rules", e);
            responseObserver.onError(Status.INTERNAL.withDescription("Failed to list alert rules").asRuntimeException());
        }
    }

    @Override
    public void updateAlertRule(UpdateAlertRuleRequest request, StreamObserver<UpdateAlertRuleResponse> responseObserver) {
        try {
            AlertRule protoRule = request.getRule();
            AlertRule rule = toDomain(protoRule.toBuilder().setUpdatedAtMs(System.currentTimeMillis()).build());

            scheduler.addOrUpdateRule(rule);

            responseObserver.onNext(UpdateAlertRuleResponse.newBuilder().setRule(toProto(rule)).build());
            responseObserver.onCompleted();
        } catch (IllegalArgumentException e) {
            responseObserver.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException());
        } catch (Exception e) {
            logger.error("Failed to update alert rule", e);
            responseObserver.onError(Status.INTERNAL.withDescription("Failed to update alert rule").asRuntimeException());
        }
    }

    @Override
    public void deleteAlertRule(DeleteAlertRuleRequest request, StreamObserver<DeleteAlertRuleResponse> responseObserver) {
        try {
            scheduler.removeRule(request.getId());
            responseObserver.onNext(DeleteAlertRuleResponse.newBuilder().setSuccess(true).build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            logger.error("Failed to delete alert rule", e);
            responseObserver.onError(Status.INTERNAL.withDescription("Failed to delete alert rule").asRuntimeException());
        }
    }

    @Override
    public void triggerAlertRule(TriggerAlertRuleRequest request, StreamObserver<TriggerAlertRuleResponse> responseObserver) {
        try {
            scheduler.triggerRule(request.getId());
            responseObserver.onNext(TriggerAlertRuleResponse.newBuilder()
                    .setSuccess(true)
                    .setMessage("Alert rule triggered")
                    .build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            logger.error("Failed to trigger alert rule", e);
            responseObserver.onError(Status.INTERNAL.withDescription("Failed to trigger alert rule").asRuntimeException());
        }
    }

    @Override
    public void getAlertHistory(GetAlertHistoryRequest request, StreamObserver<GetAlertHistoryResponse> responseObserver) {
        try {
            int limit = request.getLimit() > 0 ? request.getLimit() : 100;
            List<AlertHistoryRepository.AlertHistoryEntry> entries = scheduler.getHistoryRepository()
                    .findByRuleId(request.getRuleId(), limit);

            List<AlertHistoryEntry> protoEntries = entries.stream().map(this::toProto).collect(Collectors.toList());
            responseObserver.onNext(GetAlertHistoryResponse.newBuilder().addAllEntries(protoEntries).build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            logger.error("Failed to get alert history", e);
            responseObserver.onError(Status.INTERNAL.withDescription("Failed to get alert history").asRuntimeException());
        }
    }

    @Override
    public void acknowledgeAlert(AcknowledgeAlertRequest request, StreamObserver<AcknowledgeAlertResponse> responseObserver) {
        try {
            scheduler.getHistoryRepository().acknowledge(request.getHistoryId(), request.getAcknowledgedBy());
            responseObserver.onNext(AcknowledgeAlertResponse.newBuilder().setSuccess(true).build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            logger.error("Failed to acknowledge alert", e);
            responseObserver.onError(Status.INTERNAL.withDescription("Failed to acknowledge alert").asRuntimeException());
        }
    }

    private AlertRule toDomain(com.logstream.alert.v1.AlertRule proto) {
        return AlertRule.builder()
                .id(proto.getId())
                .name(proto.getName())
                .query(proto.getQuery())
                .thresholdCount(proto.getThresholdCount())
                .windowMinutes(proto.getWindowMinutes())
                .scheduleSeconds(proto.getScheduleSeconds())
                .cooldownMinutes(proto.getCooldownMinutes())
                .enabled(proto.getEnabled())
                .webhookUrl(proto.getWebhookUrl())
                .emailRecipients(proto.getEmailRecipients())
                .createdAtMs(proto.getCreatedAtMs())
                .updatedAtMs(proto.getUpdatedAtMs())
                .build();
    }

    private com.logstream.alert.v1.AlertRule toProto(AlertRule rule) {
        return com.logstream.alert.v1.AlertRule.newBuilder()
                .setId(rule.getId())
                .setName(rule.getName())
                .setQuery(rule.getQuery())
                .setThresholdCount(rule.getThresholdCount())
                .setWindowMinutes(rule.getWindowMinutes())
                .setScheduleSeconds(rule.getScheduleSeconds())
                .setCooldownMinutes(rule.getCooldownMinutes())
                .setEnabled(rule.isEnabled())
                .setWebhookUrl(rule.getWebhookUrl() != null ? rule.getWebhookUrl() : "")
                .setEmailRecipients(rule.getEmailRecipients() != null ? rule.getEmailRecipients() : "")
                .setCreatedAtMs(rule.getCreatedAtMs())
                .setUpdatedAtMs(rule.getUpdatedAtMs())
                .build();
    }

    private AlertHistoryEntry toProto(AlertHistoryRepository.AlertHistoryEntry entry) {
        return AlertHistoryEntry.newBuilder()
                .setId(entry.id())
                .setRuleId(entry.ruleId())
                .setRuleName(entry.ruleName())
                .setQuery(entry.query())
                .setThresholdCount(entry.thresholdCount())
                .setActualCount(entry.actualCount())
                .setWindowStartMs(entry.windowStartMs())
                .setWindowEndMs(entry.windowEndMs())
                .setFiredAtMs(entry.firedAtMs())
                .setSampleLogsJson(entry.sampleLogsJson())
                .setAcknowledged(entry.acknowledged())
                .setAcknowledgedAtMs(entry.acknowledgedAtMs())
                .setAcknowledgedBy(entry.acknowledgedBy() != null ? entry.acknowledgedBy() : "")
                .build();
    }
}