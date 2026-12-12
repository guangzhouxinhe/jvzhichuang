import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Small offline check: automatic work must not execute or instantiate private workers. */
public final class TailAcceptanceLauncherCheck {
    static volatile int calls;

    @Configuration
    @EnableScheduling
    static class Fixture {
        @Bean Object operationsWorker() { throw new AssertionError("Private worker instantiated"); }
        @Bean ApplicationRunner bootstrap() { return args -> calls++; }
        @Bean Job job() { return new Job(); }
    }
    static class Job {
        @Scheduled(fixedDelay = 1) void tick() { calls++; }
    }
    public static void main(String[] args) throws Exception {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(Fixture.class);
            context.addBeanFactoryPostProcessor(TailAcceptanceLauncher::isolate);
            context.refresh();
            Thread.sleep(100);
            if (calls != 0 || !context.getBeansOfType(ApplicationRunner.class).isEmpty()) {
                throw new AssertionError("Automatic work was not isolated");
            }
            if (context.getBean(Job.class) == null) throw new AssertionError("Business bean removed");
        }
        System.out.println("TAIL_ACCEPTANCE_ISOLATION_OK");
    }
}
