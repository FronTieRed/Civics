package dev.fosse.civics.core;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** E§2.3: only the ledger, debts (creditMint), the bank and the admin adjustment may name WORLD or mint/burn. */
class OnlyTwoMintsTest {
    static final List<String> TOKENS = List.of("Ledger.WORLD", ".mint(", ".burn(", "creditMint(");
    static final Set<String> ALLOWED = Set.of("Ledger.java", "DebtService.java", "BankService.java",
        "AdminMoney.java");

    @Test void worldAndMintBurnAppearOnlyInTheAllowedFiles() throws IOException {
        Path main = Path.of("src", "main");
        assertTrue(Files.isDirectory(main), "run from the project root: " + main.toAbsolutePath());
        List<String> offenders = new ArrayList<>();
        int scanned = 0;
        try (Stream<Path> files = Files.walk(main)) {
            for (Path f : (Iterable<Path>) files.filter(Files::isRegularFile)::iterator) {
                scanned++;
                if (ALLOWED.contains(f.getFileName().toString())) {
                    continue;
                }
                List<String> lines = Files.readAllLines(f, StandardCharsets.ISO_8859_1); // any bytes; tokens are ASCII
                for (int n = 0; n < lines.size(); n++) {
                    for (String token : TOKENS) {
                        if (lines.get(n).contains(token)) {
                            offenders.add(main.relativize(f) + ":" + (n + 1) + " " + token);
                        }
                    }
                }
            }
        }
        assertTrue(scanned > 50, "scanned only " + scanned + " files");
        assertEquals(List.of(), offenders);
    }
}
