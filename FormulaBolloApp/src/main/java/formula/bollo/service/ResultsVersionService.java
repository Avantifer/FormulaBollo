package formula.bollo.service;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import formula.bollo.entity.Race;
import formula.bollo.entity.Result;
import formula.bollo.repository.RaceRepository;
import formula.bollo.repository.ResultRepository;
import formula.bollo.repository.SprintRepository;
import formula.bollo.utils.ResultsVersion;

@Service
public class ResultsVersionService {
    private final RaceRepository races;
    private final ResultRepository results;
    private final SprintRepository sprints;

    public ResultsVersionService(RaceRepository races, ResultRepository results, SprintRepository sprints) {
        this.races = races;
        this.results = results;
        this.sprints = sprints;
    }

    // Called within the writer's transaction, before any reads of stored results.
    public void lockRace(int raceId) {
        races.findByIdForUpdate(raceId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No se ha encontrado la carrera"));
    }

    public void requireCurrent(int raceId, String expected, boolean sprint) {
        lockRace(raceId);
        if (expected == null || expected.isBlank() || !expected.equals(current(raceId, sprint))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Otra sesión ha modificado los resultados. Recarga los datos de la carrera antes de guardar.");
        }
    }

    public String current(int raceId, boolean sprint) {
        return sprint ? ResultsVersion.sprints(sprints.findByRaceId(raceId))
                : results(raceId, results.findByRaceId(raceId));
    }

    public String results(int raceId, List<Result> rows) {
        return ResultsVersion.results(rows, races.findById((long) raceId).map(Race::getDateStart).orElse(null));
    }
}
