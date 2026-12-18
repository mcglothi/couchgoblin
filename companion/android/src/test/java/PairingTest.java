package net.timmcg.couchgoblin.companion;

import java.nio.file.Files;
import java.nio.file.Paths;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class PairingTest {
    @Test public void sharedLinks() throws Exception {
        for (String row : Files.readAllLines(Paths.get("../tests/links.tsv"))) {
            if (row.startsWith("#")) continue;
            String[] item = row.split("\t");
            assertEquals(item[0].equals("-") ? null : item[0], Pairing.origin(item[1]));
        }
    }
}
