package cn.iocoder.yudao.module.parking.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;

@Component
@ConditionalOnProperty(prefix = "mr", name = "environment", havingValue = "dev")
public class DevelopmentSeed implements ApplicationRunner {
    private final DataSource dataSource;

    public DevelopmentSeed(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) {
        // Never recreate renamed demo lanes or devices on restart.
        var jdbc = new org.springframework.jdbc.core.JdbcTemplate(dataSource);
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM park_project)", Boolean.class))) return;
        var seed = new ResourceDatabasePopulator(new ClassPathResource("db/parking-seed/dev-devices.sql"),
                new ClassPathResource("db/parking-seed/dev-parking.sql"));
        seed.execute(dataSource);
    }
}
