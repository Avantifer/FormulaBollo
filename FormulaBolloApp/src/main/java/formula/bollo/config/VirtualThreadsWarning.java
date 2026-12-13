package formula.bollo.config;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
public class VirtualThreadsWarning {
    public VirtualThreadsWarning(Environment environment) {
        if (environment.getProperty("spring.threads.virtual.enabled", Boolean.class, false)) {
            log.error("spring.threads.virtual.enabled está activado: los hilos virtuales pueden bloquear la aplicación en Java 21");
        }
    }
}
