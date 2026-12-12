import java.util.Set;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import java.util.Map;

/** External maintenance entrypoint; never package this in the production application. */
public final class TailAcceptanceLauncher {
    static final Set<String> PRIVATE_WORKERS = Set.of(
        "operationsWorker", "operationsMaintenance", "operationsAlertScheduler",
        "monitoringDigestScheduler", "virtualAvatarWorker", "arkAvatarRecoveryWorker");

    static void isolate(ConfigurableListableBeanFactory factory) {
        var registry = (BeanDefinitionRegistry) factory;
        String scheduled = "org.springframework.context.annotation.internalScheduledAnnotationProcessor";
        if (registry.containsBeanDefinition(scheduled)) registry.removeBeanDefinition(scheduled);
        for (String name : PRIVATE_WORKERS) {
            if (registry.containsBeanDefinition(name)) registry.removeBeanDefinition(name);
        }
        for (Class<?> type : new Class<?>[]{ApplicationRunner.class, CommandLineRunner.class}) {
            for (String name : factory.getBeanNamesForType(type, false, false)) {
                // AuthService needs this bean; internal mode makes its runner a no-op.
                if (name.equals("platformAdminBootstrap")) continue;
                registry.removeBeanDefinition(name);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        var app = new SpringApplication(Class.forName("com.antshorttv.AntShortTvApplication"));
        app.addInitializers(context -> {
            var env = context.getEnvironment();
            String url = env.getProperty("spring.datasource.url", "");
            if (!url.equals("jdbc:mysql://127.0.0.1:3306/antv_tail_acceptance_20261130")) {
                throw new IllegalArgumentException("Only the dedicated empty acceptance database is permitted.");
            }
            String root = env.getProperty("ai.workflow-agent.skill-root", "");
            if (!root.equals("/opt/antv/tail-acceptance/skills")) {
                throw new IllegalArgumentException("An isolated Skill directory is required.");
            }
            env.getPropertySources().addFirst(new MapPropertySource("acceptance-safety", Map.of(
                "server.address", "127.0.0.1", "server.port", "18084",
                "ark.avatar.worker-enabled", "false", "monitoring.enabled", "false",
                "query-cache.enabled", "false", "app.internal-mode", "true",
                "auth.platform.initial-admin-mobile", "13800000997",
                "PLATFORM_INITIAL_ADMIN_PASSWORD", env.getProperty("TAIL_ACCEPTANCE_PASSWORD", ""))));
            context.addBeanFactoryPostProcessor(TailAcceptanceLauncher::isolate);
        });
        var context = app.run(args);
        if (Boolean.getBoolean("tail.acceptance.console")) {
            try (context; var input = new java.util.Scanner(System.in)) {
                System.out.println("TAIL_ACCEPTANCE_CONSOLE_READY bootstrap|fund|clips|runs|videos|stop");
                while (input.hasNextLine()) {
                    String command = input.nextLine().trim();
                    if (command.equals("stop")) break;
                    if (command.equals("reconcile-precall-1")) {
                        var jdbc = context.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
                        new org.springframework.transaction.support.TransactionTemplate(
                            context.getBean(org.springframework.transaction.PlatformTransactionManager.class))
                            .executeWithoutResult(status -> {
                                var ids = jdbc.queryForList("select id from ai_video_task where id=1 "
                                    + "and tenant_id=900000001 and project_id=900000001 and storyboard_id=3 "
                                    + "and execution_id=1 and status='FAILED' and external_status='SUBMIT_UNKNOWN' "
                                    + "and external_task_id is null for update", Long.class);
                                if (ids.size() != 1 || jdbc.queryForObject("select count(*) from ai_call_log", Long.class) != 0
                                    || jdbc.queryForObject("select count(*) from ai_video_result", Long.class) != 0) {
                                    throw new IllegalStateException("Pre-call evidence no longer matches; stop reconciliation");
                                }
                                Long reservation = jdbc.queryForObject("select id from ai_point_reservation "
                                    + "where execution_id=1 and tenant_id=900000001 and status='SETTLEMENT_REVIEW_REQUIRED'",
                                    Long.class);
                                var settled = context.getBean(com.antshorttv.points.AiPointSettlementService.class)
                                    .finalizeOutcome(reservation, com.antshorttv.points.AiSettlementOutcome.PRE_CALL_CANCELED,
                                        java.util.Map.of(), 1L, null, "tail-acceptance-precall-1");
                                jdbc.update("update ai_video_task set external_status='PRE_CALL_FAILED', "
                                    + "error_message='Acceptance launcher closed during admission commit; verified candidate bytecode and stack before provider invocation' where id=1");
                                jdbc.update("update ai_execution_task set point_settlement_status=?,released_points=?, "
                                    + "settled_points=?,error_code='PRE_CALL_FAILED' where id=1",
                                    settled.status, settled.releasedPoints, settled.settledPoints);
                                jdbc.update("update ai_execution_attempt set status='FAILED',error_code='PRE_CALL_FAILED', "
                                    + "finished_at=now() where execution_id=1 and status='STARTED'");
                                jdbc.update("update video_continuation_step set status='FAILED' "
                                    + "where run_id=1 and storyboard_id=3 and task_id=1 and status='SUBMIT_UNKNOWN'");
                            });
                        System.out.println("TAIL_ACCEPTANCE_PRECALL_RECONCILED");
                        continue;
                    }
                    if (command.equals("fund")) {
                        var jdbc = context.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
                        Long tenant = jdbc.queryForObject("select id from tenant where id=900000001 "
                            + "and name='Tail 2s isolated COS acceptance 20261130'", Long.class);
                        Long user = jdbc.queryForObject("select id from app_user where mobile='13800000997'", Long.class);
                        Object points = context.getBean("pointAccountingService");
                        var grant = points.getClass().getMethod("grant", Long.class, Long.class,
                            java.math.BigDecimal.class, String.class, String.class);
                        new org.springframework.transaction.support.TransactionTemplate(
                            context.getBean(org.springframework.transaction.PlatformTransactionManager.class))
                            .executeWithoutResult(status -> {
                                try {
                                    grant.invoke(points, tenant, user, new java.math.BigDecimal("13000"),
                                        "tail-acceptance-20261130", "Isolated acceptance credit; not a customer payment");
                                } catch (ReflectiveOperationException error) {
                                    throw new IllegalStateException("Acceptance funding failed", error);
                                }
                            });
                        System.out.println("TAIL_ACCEPTANCE_FUND_FINISHED");
                        continue;
                    }
                    if (command.equals("bootstrap")) {
                        Class<?> type = Class.forName("com.antshorttv.internal.InitialAdministratorBootstrap");
                        var runner = (ApplicationRunner) context.getAutowireCapableBeanFactory().createBean(type);
                        new org.springframework.transaction.support.TransactionTemplate(
                            context.getBean(org.springframework.transaction.PlatformTransactionManager.class))
                            .executeWithoutResult(status -> {
                                try { runner.run(new org.springframework.boot.DefaultApplicationArguments()); }
                                catch (Exception error) { throw new IllegalStateException("Acceptance bootstrap failed", error); }
                            });
                        System.out.println("TAIL_ACCEPTANCE_BOOTSTRAP_FINISHED");
                        continue;
                    }
                    String bean;
                    String method;
                    switch (command) {
                        case "clips" -> { bean = "tailClipScheduler"; method = "tick"; }
                        case "runs" -> { bean = "videoContinuationRunScheduler"; method = "tick"; }
                        case "videos" -> { bean = "aiVideoTaskScheduler"; method = "pollDueTasks"; }
                        default -> { System.out.println("UNKNOWN_COMMAND"); continue; }
                    }
                    Object target = context.getBean(bean);
                    var action = target.getClass().getMethod(method);
                    action.setAccessible(true);
                    action.invoke(target);
                    // Schedulers enqueue work; keep the datasource alive until workers release their slots.
                    var pools = context.getBean(com.antshorttv.execution.AiExecutionPools.class);
                    while (pools.snapshot().values().stream().anyMatch(pool ->
                        ((Number) pool.get("reserved")).intValue() > 0
                            || ((Number) pool.get("active")).intValue() > 0)) {
                        Thread.sleep(1000);
                    }
                    System.out.println("TAIL_ACCEPTANCE_COMMAND_FINISHED " + command);
                }
            }
        }
    }
}
