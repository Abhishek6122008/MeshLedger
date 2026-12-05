package com.meshledger;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Fineract lesson 5: every migration file must be listed in the master
 * changelog. One that isn't would never run, and nothing else would notice
 * until the app met a database without it.
 */
class ChangelogRegistrationTest {

    @Test
    void everyMigrationIsListedInTheMasterChangelog() throws Exception {
        var resolver = new PathMatchingResourcePatternResolver();
        String master = resolver.getResource("classpath:db/changelog/db.changelog-master.yaml")
                .getContentAsString(StandardCharsets.UTF_8);
        Resource[] changes = resolver.getResources("classpath:db/changelog/changes/*.yaml");
        assertTrue(changes.length > 0, "no migrations found");
        List<String> missing = new ArrayList<>();
        for (Resource change : changes) {
            String path = "db/changelog/changes/" + change.getFilename();
            if (!master.contains("file: " + path)) missing.add(path);
        }
        assertTrue(missing.isEmpty(), "not listed in db.changelog-master.yaml: " + missing);
    }
}
