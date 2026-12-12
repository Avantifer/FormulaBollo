package formula.bollo.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import formula.bollo.entity.Result;
import jakarta.transaction.Transactional;

@Repository
public interface ResultRepository extends JpaRepository<Result, Long> {

    @Query("SELECT r FROM Result r WHERE r.race.finished = 1")
    List<Result> findPublished();

    @Query("""
            SELECT r FROM Result r JOIN FETCH r.race race JOIN FETCH race.season LEFT JOIN FETCH r.position
            JOIN FETCH r.driver d JOIN FETCH d.season JOIN FETCH d.team t LEFT JOIN FETCH t.season
            WHERE (:season = 0 OR race.season.number = :season) ORDER BY r.id
            """)
    List<Result> findForStatistics(int season);

    @Query("""
            SELECT r FROM Result r JOIN FETCH r.race race LEFT JOIN FETCH race.season rs LEFT JOIN FETCH r.position
            JOIN FETCH r.driver d LEFT JOIN FETCH d.season ds JOIN FETCH d.team t LEFT JOIN FETCH t.season ts
            WHERE (:season = 0 OR rs.number = :season OR ds.number = :season OR ts.number = :season) ORDER BY r.id
            """)
    List<Result> findForOverview(int season);

    @Modifying
    @Transactional
    @Query("DELETE FROM Result r WHERE r.race.id = :raceId")
    void deleteByRaceId(int raceId);

    @Query("SELECT r FROM Result r WHERE r.race.finished = 1 AND r.race.season.number = :seasonNumber")
    List<Result> findBySeason(int seasonNumber);

    @Query("SELECT r FROM Result r WHERE r.race.finished = 1 AND r.race.season.number = :seasonNumber AND r.driver.id IN :driverIds")
    List<Result> findBySeasonAndDrivers(int seasonNumber, List<Long> driverIds);

    @Query("""
            SELECT r FROM Result r LEFT JOIN FETCH r.race race LEFT JOIN FETCH race.season
            LEFT JOIN FETCH r.position LEFT JOIN FETCH r.driver d LEFT JOIN FETCH d.season
            LEFT JOIN FETCH d.team t LEFT JOIN FETCH t.season WHERE r.race.id = :raceId
            """)
    List<Result> findByRaceId(int raceId);

    @Query("SELECT r FROM Result r WHERE r.race.finished = 1 AND r.driver.id IN :driverIds")
    List<Result> findByDriverIds(List<Long> driverIds);

    /** Resultados con carrera y posición ya cargadas: las estadísticas del piloto se calculan en memoria. */
    @Query("SELECT r FROM Result r JOIN FETCH r.race LEFT JOIN FETCH r.position WHERE r.race.finished = 1 AND r.driver.id IN :driverIds")
    List<Result> findWithRaceAndPositionByDriverIds(List<Long> driverIds);

    @Query("""
            SELECT r FROM Result r JOIN FETCH r.race race LEFT JOIN FETCH race.season
            LEFT JOIN FETCH r.position WHERE r.race.finished = 1 AND r.driver.id IN :driverIds
            """)
    List<Result> findForTeamInfoByDriverIds(List<Long> driverIds);

}
