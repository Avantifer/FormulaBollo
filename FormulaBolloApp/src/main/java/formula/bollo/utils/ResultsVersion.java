package formula.bollo.utils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Collectors;

import formula.bollo.entity.Result;
import formula.bollo.entity.Sprint;

public final class ResultsVersion {
    public static final String HEADER = "X-Results-Version";

    private ResultsVersion() {}

    public static String results(List<Result> rows, LocalDateTime dateStart) {
        // La BD puede redondear las fracciones al guardar; la version comparte la precision de segundos.
        return hash((dateStart == null ? null : dateStart.truncatedTo(ChronoUnit.SECONDS)) + ";"
                + rows.stream().map(row -> row.getDriver().getId() + ":"
                + (row.getPosition() == null ? "null" : row.getPosition().getId() + ":" + row.getPosition().getPositionNumber())
                + ":" + row.getPole() + ":" + row.getFastlap()).sorted().collect(Collectors.joining(";")));
    }

    public static String sprints(List<Sprint> rows) {
        return hash(rows.stream().map(row -> row.getDriver().getId() + ":"
                + (row.getPosition() == null ? "null" : row.getPosition().getId() + ":" + row.getPosition().getPositionNumber()))
                .sorted().collect(Collectors.joining(";")));
    }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
