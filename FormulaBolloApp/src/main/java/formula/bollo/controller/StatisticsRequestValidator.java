package formula.bollo.controller;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import formula.bollo.repository.DriverRepository;
import formula.bollo.repository.SeasonRepository;
import formula.bollo.utils.Constants;

@Component
public class StatisticsRequestValidator {
    private final SeasonRepository seasons;
    private final DriverRepository drivers;

    public StatisticsRequestValidator(SeasonRepository seasons, DriverRepository drivers) {
        this.seasons = seasons;
        this.drivers = drivers;
    }

    public void validateSeason(Integer season) {
        validateSeason(season, HttpStatus.NOT_FOUND);
    }

    public void validateSeasonBadRequest(Integer season) {
        validateSeason(season, HttpStatus.BAD_REQUEST);
    }

    private void validateSeason(Integer season, HttpStatus missingSeasonStatus) {
        if (season == null || season < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid season");
        }
        if (season != 0 && seasons.findByNumber(season) == null) {
            throw new ResponseStatusException(missingSeasonStatus, "Season not found");
        }
    }

    public List<String> canonicalPair(int season, String a, String b) {
        if (invalidName(a) || invalidName(b) || a.strip().equalsIgnoreCase(b.strip())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Two distinct driver names are required");
        }
        String first = canonicalName(season, a.strip());
        String second = canonicalName(season, b.strip());
        if (first.strip().equalsIgnoreCase(second.strip())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Two distinct driver names are required");
        }
        return List.of(first, second);
    }

    private boolean invalidName(String name) {
        return name == null || name.length() > 100 || name.isBlank();
    }

    private String canonicalName(int season, String name) {
        return drivers.findCanonicalNames(season, name).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Driver not found"));
    }

    public List<Long> canonicalIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        if (ids.size() > Constants.MAX_SPECIFIC_DRIVER_IDS || ids.stream().anyMatch(Objects::isNull)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Demasiados pilotos en la consulta");
        }
        if (ids.stream().anyMatch(id -> id <= 0) || new HashSet<>(ids).size() != ids.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid driver IDs");
        }
        List<Long> sorted = ids.stream().sorted().toList();
        if (drivers.countByIdIn(sorted) != sorted.size()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Driver not found");
        }
        return sorted;
    }
}
