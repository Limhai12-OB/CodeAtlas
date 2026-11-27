package dev.codeatlas.shared.ops;

import dev.codeatlas.engine.EngineInfo;
import java.util.Map;
import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.stereotype.Component;

/** Exposes the analysis engine version on {@code /actuator/info}. */
@Component
class EngineInfoContributor implements InfoContributor {

    @Override
    public void contribute(Info.Builder builder) {
        builder.withDetail("analysisEngine", Map.of("version", EngineInfo.version()));
    }
}
