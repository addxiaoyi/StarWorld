package dev.starworld.society;

import dev.starworld.domain.Definitions;
import dev.starworld.domain.WorldState.*;
import dev.starworld.persistence.WorldStore;
import dev.starworld.society.SocietyState.*;
import java.sql.SQLException;
import java.util.*;

/** Population and real service effects commit with the city's existing industry settlement. */
public final class SocietyService {
  private final WorldStore store;
  private final SocietyDefinitions settings;
  private final Set<String> productionTypes;
  private final SocietyHistory history;

  public SocietyService(WorldStore store, Definitions definitions, SocietyDefinitions settings)
      throws SQLException {
    this.store = store;
    this.settings = settings;
    Set<String> types = new HashSet<>();
    definitions.recipes().forEach(r -> types.add(r.building()));
    productionTypes = Set.copyOf(types);
    store.tx(
        s -> {
          s.execute(
              "CREATE TABLE IF NOT EXISTS society_city(city TEXT PRIMARY KEY REFERENCES"
                  + " city_state(id),nation TEXT NOT NULL,period INTEGER NOT NULL,population"
                  + " INTEGER NOT NULL,housing INTEGER NOT NULL,food_required INTEGER NOT"
                  + " NULL,food_consumed INTEGER NOT NULL,feast_served INTEGER NOT"
                  + " NULL,satisfaction REAL NOT NULL,attractiveness REAL NOT NULL,at_war INTEGER"
                  + " NOT NULL,tax_known INTEGER NOT NULL,tax_pressure REAL NOT NULL,net_migration"
                  + " INTEGER NOT NULL,works TEXT)");
          s.execute(
              "CREATE TABLE IF NOT EXISTS society_occupation(city TEXT NOT NULL REFERENCES"
                  + " society_city(city),occupation TEXT NOT NULL,jobs INTEGER NOT NULL,employed"
                  + " INTEGER NOT NULL,PRIMARY KEY(city,occupation))");
          s.execute(
              "CREATE TABLE IF NOT EXISTS society_metric(city TEXT NOT NULL REFERENCES"
                  + " society_city(city),kind TEXT NOT NULL,id TEXT NOT NULL,value REAL NOT"
                  + " NULL,PRIMARY KEY(city,kind,id))");
          s.execute(
              "CREATE TABLE IF NOT EXISTS society_facility(city TEXT NOT NULL REFERENCES"
                  + " society_city(city),type TEXT NOT NULL,maintained INTEGER NOT NULL,productive"
                  + " INTEGER NOT NULL,PRIMARY KEY(city,type))");
          s.execute(
              "CREATE TABLE IF NOT EXISTS society_migration(source TEXT NOT NULL REFERENCES"
                  + " society_city(city),target TEXT NOT NULL REFERENCES society_city(city),period"
                  + " INTEGER NOT NULL,residents INTEGER NOT NULL,PRIMARY KEY(source,period))");
          return null;
        });
    history = new SocietyHistory(store);
  }

  public SocietyDefinitions settings() {
    return settings;
  }

  public SocietyHistory.Page historyAfter(long sequence, int limit) throws SQLException {
    return history.after(sequence, limit);
  }

  public Optional<View> view(UUID city) throws SQLException {
    var rows =
        store.query(
            "SELECT s.* FROM society_city s JOIN city_state c ON c.id=s.city AND c.nation=s.nation"
                + " WHERE s.city=?",
            r ->
                new View(
                    city,
                    UUID.fromString(r.getString("nation")),
                    r.getLong("period"),
                    r.getLong("population"),
                    r.getLong("housing"),
                    r.getLong("food_required"),
                    r.getLong("food_consumed"),
                    r.getLong("feast_served"),
                    r.getDouble("satisfaction"),
                    r.getDouble("attractiveness"),
                    r.getInt("at_war") == 1,
                    r.getInt("tax_known") == 1,
                    r.getDouble("tax_pressure"),
                    r.getLong("net_migration"),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    List.of(),
                    Optional.ofNullable(r.getString("works"))),
            city);
    if (rows.isEmpty()) return Optional.empty();
    View v = rows.getFirst();
    Map<String, Occupation> occupations = new TreeMap<>();
    store.query(
        "SELECT occupation,jobs,employed FROM society_occupation WHERE city=? ORDER BY occupation",
        r -> {
          String id = r.getString(1);
          occupations.put(id, new Occupation(id, r.getLong(2), r.getLong(3)));
          return 0;
        },
        city);
    List<Facility> facilities =
        store.query(
            "SELECT type,maintained,productive FROM society_facility WHERE city=? ORDER BY type",
            r -> new Facility(r.getString(1), r.getLong(2), r.getLong(3)),
            city);
    long migration =
        store
            .query(
                "SELECT COALESCE(SUM(CASE WHEN target=? THEN residents ELSE -residents END),0) FROM"
                    + " society_migration WHERE (source=? OR target=?) AND period=?",
                r -> r.getLong(1),
                city,
                city,
                city,
                v.period())
            .getFirst();
    return Optional.of(
        new View(
            city,
            v.nationId(),
            v.period(),
            v.population(),
            v.housing(),
            v.foodRequired(),
            v.foodConsumed(),
            v.foodServedByFeasts(),
            v.satisfaction(),
            v.attractiveness(),
            v.atWar(),
            v.taxKnown(),
            v.taxPressure(),
            migration,
            occupations,
            metrics(city, "service"),
            metrics(city, "demand"),
            facilities,
            v.publicWorks()));
  }

  public List<Migration> migrations(UUID city) throws SQLException {
    return List.copyOf(
        store.query(
            "SELECT source,target,period,residents FROM society_migration WHERE source=? OR"
                + " target=? ORDER BY period DESC,source LIMIT 50",
            r ->
                new Migration(
                    UUID.fromString(r.getString(1)),
                    UUID.fromString(r.getString(2)),
                    r.getLong(3),
                    r.getLong(4)),
            city,
            city));
  }

  public double productionMultiplier(UUID city, UUID nation) throws SQLException {
    Optional<View> previous = view(city);
    if (previous.isEmpty() || !previous.get().nationId().equals(nation)) return 1;
    return settings.minimumProduction()
        + (settings.maximumProduction() - settings.minimumProduction())
            * previous.get().satisfaction()
            / 100;
  }

  public View settle(
      CoreCity core,
      CityView city,
      long period,
      Set<UUID> maintained,
      Set<UUID> productive,
      boolean atWar,
      Map<String, Double> taxRates,
      long successfulTrades,
      Optional<String> operatingWorks)
      throws SQLException {
    return settle(
        core,
        city,
        period,
        maintained,
        productive,
        atWar,
        taxRates,
        successfulTrades,
        operatingWorks,
        Map.of());
  }

  /**
   * External jobs come from city-authorized, distinct real equipment captured before settlement.
   */
  public View settle(
      CoreCity core,
      CityView city,
      long period,
      Set<UUID> maintained,
      Set<UUID> productive,
      boolean atWar,
      Map<String, Double> taxRates,
      long successfulTrades,
      Optional<String> operatingWorks,
      Map<String, Long> externalJobs)
      throws SQLException {
    return store.tx(
        s -> {
          Optional<View> saved = view(city.id());
          if (saved.isPresent() && saved.get().period() >= period) return saved.get();
          long population =
              s
                  .query(
                      "SELECT population FROM society_city WHERE city=?",
                      r -> r.getLong(1),
                      city.id())
                  .stream()
                  .findFirst()
                  .orElse(settings.initialPopulation());
          long housing = settings.baseHousing();
          Map<String, Long> jobs = new TreeMap<>();
          Map<String, Double> services = new TreeMap<>();
          Map<String, long[]> facilities = new TreeMap<>();
          for (Building building : city.buildings())
            if (maintained.contains(building.id()) && building.nationId().equals(core.nationId())) {
              boolean working =
                  !productionTypes.contains(building.type()) || productive.contains(building.id());
              long[] levels = facilities.computeIfAbsent(building.type(), ignored -> new long[2]);
              levels[0] += building.level();
              if (productive.contains(building.id())) levels[1] += building.level();
              var definition = settings.facilities().get(building.type());
              if (definition == null) continue;
              housing += definition.housing() * building.level();
              if (working)
                jobs.merge(
                    definition.occupation(), definition.jobs() * building.level(), Long::sum);
              definition
                  .services()
                  .forEach(
                      (id, amount) -> services.merge(id, amount * building.level(), Double::sum));
            }
          externalJobs.forEach((occupation, count) -> jobs.merge(occupation, count, Long::sum));
          operatingWorks.ifPresent(
              id ->
                  settings
                      .publicWorks()
                      .getOrDefault(id, Map.of())
                      .forEach((service, amount) -> services.merge(service, amount, Double::sum)));
          long start = Math.max(0, period - settings.serviceWindow() + 1);
          Map<String, Long> life = new HashMap<>();
          s.query(
              "SELECT kind,COUNT(DISTINCT CASE WHEN kind='decoration' THEN source ELSE id END) FROM"
                  + " life_action WHERE city=? AND nation=? AND period>=? AND period<=? AND"
                  + " eligible=1 GROUP BY kind",
              r -> {
                life.put(r.getString(1), r.getLong(2));
                return 0;
              },
              city.id(),
              core.nationId(),
              start,
              period);
          services.merge("furniture", (double) life.getOrDefault("decoration", 0L), Double::sum);
          services.merge("culture", (double) life.getOrDefault("concert", 0L), Double::sum);
          services.merge("food", (double) life.getOrDefault("feast", 0L), Double::sum);
          long transport =
              s.query(
                      "SELECT COALESCE(SUM(level),0) FROM logistics_node WHERE city=? AND nation=?"
                          + " AND enabled=1 AND last_maintenance=? AND maintained=1",
                      r -> r.getLong(1),
                      city.id(),
                      core.nationId(),
                      period)
                  .getFirst();
          services.merge(
              "transport",
              (double) transport + Math.min(settings.deliveryServiceLimit(), successfulTrades),
              Double::sum);
          // A feast supports the residents during the period in which its real meal was consumed.
          long feasts =
              s.query(
                      "SELECT COUNT(*) FROM life_action WHERE city=? AND nation=? AND kind='feast'"
                          + " AND period=? AND eligible=1",
                      r -> r.getLong(1),
                      city.id(),
                      core.nationId(),
                      period)
                  .getFirst();
          long feastServed = Math.min(population, feasts * settings.peoplePerFeast());
          long foodRequired =
              (Math.max(0, population - feastServed) + settings.peoplePerFood() - 1)
                  / settings.peoplePerFood();
          long available = s.stock(city.id()).getOrDefault(settings.foodItem(), 0L),
              consumed = Math.min(foodRequired, available);
          if (consumed > 0) s.stock(city.id(), settings.foodItem(), available - consumed);
          long totalJobs = jobs.values().stream().mapToLong(Long::longValue).sum();
          double food = ratio(consumed * settings.peoplePerFood() + feastServed, population),
              employment = ratio(totalJobs, population),
              homes = ratio(housing, population);
          Map<String, Double> coverage = new TreeMap<>();
          for (var service : services.entrySet())
            coverage.put(
                service.getKey(),
                ratio(service.getValue() * settings.residentsPerService(), population));
          coverage.put("food", food);
          coverage.put("employment", employment);
          coverage.put("housing", homes);
          double taxPressure =
              Math.min(
                  1,
                  taxRates.entrySet().stream()
                      .mapToDouble(
                          entry ->
                              entry.getValue()
                                  * settings.taxWeights().getOrDefault(entry.getKey(), 0.0))
                      .sum());
          double satisfaction =
              clamp(
                  settings.baseSatisfaction()
                      + settings.satisfactionWeights().entrySet().stream()
                          .mapToDouble(
                              entry ->
                                  entry.getValue() * coverage.getOrDefault(entry.getKey(), 0.0))
                          .sum()
                      - settings.taxWeight() * taxPressure
                      - (atWar ? settings.warPenalty() : 0),
                  0,
                  100);
          double attractiveness =
              clamp(
                  satisfaction
                      + settings.commerceAttraction() * coverage.getOrDefault("commerce", 0.0),
                  0,
                  100);
          Map<String, Double> demands = new TreeMap<>();
          for (String id :
              List.of(
                  "food",
                  "employment",
                  "housing",
                  "water",
                  "health",
                  "culture",
                  "furniture",
                  "transport",
                  "security")) demands.put(id, 100 * (1 - coverage.getOrDefault(id, 0.0)));
          demands.put("tax_relief", taxPressure * 100);
          demands.put("peace", atWar ? 100.0 : 0.0);
          s.execute(
              "INSERT INTO"
                  + " society_city(city,nation,period,population,housing,food_required,food_consumed,feast_served,satisfaction,attractiveness,at_war,tax_known,tax_pressure,net_migration,works)"
                  + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,0,?) ON CONFLICT(city) DO UPDATE SET"
                  + " nation=excluded.nation,period=excluded.period,population=excluded.population,housing=excluded.housing,food_required=excluded.food_required,food_consumed=excluded.food_consumed,feast_served=excluded.feast_served,satisfaction=excluded.satisfaction,attractiveness=excluded.attractiveness,at_war=excluded.at_war,tax_known=excluded.tax_known,tax_pressure=excluded.tax_pressure,net_migration=0,works=excluded.works",
              city.id(),
              core.nationId(),
              period,
              population,
              Math.min(settings.maximumPopulation(), housing),
              foodRequired,
              consumed,
              feastServed,
              satisfaction,
              attractiveness,
              atWar ? 1 : 0,
              taxRates.isEmpty() ? 0 : 1,
              taxPressure,
              operatingWorks.orElse(null));
          saveOccupations(city.id(), population, jobs);
          s.execute("DELETE FROM society_facility WHERE city=?", city.id());
          for (var facility : facilities.entrySet())
            s.execute(
                "INSERT INTO society_facility(city,type,maintained,productive) VALUES(?,?,?,?)",
                city.id(),
                facility.getKey(),
                facility.getValue()[0],
                facility.getValue()[1]);
          s.execute("DELETE FROM society_metric WHERE city=?", city.id());
          saveMetrics(city.id(), "service", coverage);
          saveMetrics(city.id(), "demand", demands);
          double effect =
              settings.profileImpact()
                  * (satisfaction - settings.neutralSatisfaction())
                  / Math.max(settings.neutralSatisfaction(), 100 - settings.neutralSatisfaction());
          s.execute(
              "UPDATE evolution_city SET"
                  + " stability=MAX(0,MIN(100,stability+?)),prosperity=MAX(0,MIN(100,prosperity+?))"
                  + " WHERE city=?",
              effect,
              effect,
              city.id());
          migrate(city.id(), period, attractiveness);
          View outcome = view(city.id()).orElseThrow();
          history.append(outcome);
          return outcome;
        });
  }

  private void migrate(UUID source, long period, double attractiveness) throws SQLException {
    record Target(UUID city, long population, long housing, long jobs, double attractiveness) {}
    List<Target> targets =
        store.query(
            "SELECT t.city,t.population,t.housing,t.attractiveness,COALESCE((SELECT SUM(jobs) FROM"
                + " society_occupation o WHERE o.city=t.city),0) AS jobs FROM society_city t JOIN"
                + " city_state c ON c.id=t.city AND c.nation=t.nation JOIN city_authority a ON"
                + " a.city=c.id AND a.active=1 WHERE t.city<>? AND t.period>=? AND t.period<=? AND"
                + " t.attractiveness>=? AND t.at_war=0 AND t.population<t.housing ORDER BY"
                + " t.attractiveness DESC,t.city",
            r ->
                new Target(
                    UUID.fromString(r.getString("city")),
                    r.getLong("population"),
                    r.getLong("housing"),
                    r.getLong("jobs"),
                    r.getDouble("attractiveness")),
            source,
            Math.max(0, period - 1),
            period,
            attractiveness + settings.migrationAdvantage());
    View from = view(source).orElseThrow();
    for (Target target : targets) {
      long room =
          Math.min(target.housing(), Math.min(target.jobs(), settings.maximumPopulation()))
              - target.population();
      long moving = Math.min(from.population(), Math.min(settings.maximumMigration(), room));
      if (moving <= 0) continue;
      store.execute(
          "UPDATE society_city SET population=population-?,net_migration=net_migration-? WHERE"
              + " city=?",
          moving,
          moving,
          source);
      store.execute(
          "UPDATE society_city SET population=population+?,net_migration=net_migration+? WHERE"
              + " city=?",
          moving,
          moving,
          target.city());
      reassign(source);
      reassign(target.city());
      store.execute(
          "INSERT INTO society_migration(source,target,period,residents) VALUES(?,?,?,?)",
          source,
          target.city(),
          period,
          moving);
      break;
    }
  }

  private void reassign(UUID city) throws SQLException {
    View v = view(city).orElseThrow();
    Map<String, Long> jobs = new TreeMap<>();
    v.occupations().forEach((id, o) -> jobs.put(id, o.jobs()));
    saveOccupations(city, v.population(), jobs);
  }

  private void saveOccupations(UUID city, long population, Map<String, Long> jobs)
      throws SQLException {
    long total = jobs.values().stream().mapToLong(Long::longValue).sum(),
        workers = Math.min(population, total),
        assigned = 0;
    Map<String, Long> employed = new TreeMap<>();
    for (var job : jobs.entrySet()) {
      long count = total == 0 ? 0 : workers * job.getValue() / total;
      employed.put(job.getKey(), count);
      assigned += count;
    }
    for (var job : jobs.entrySet()) {
      if (assigned >= workers) break;
      if (employed.get(job.getKey()) < job.getValue()) {
        employed.merge(job.getKey(), 1L, Long::sum);
        assigned++;
      }
    }
    store.execute("DELETE FROM society_occupation WHERE city=?", city);
    for (var job : jobs.entrySet())
      store.execute(
          "INSERT INTO society_occupation(city,occupation,jobs,employed) VALUES(?,?,?,?)",
          city,
          job.getKey(),
          job.getValue(),
          employed.get(job.getKey()));
  }

  private Map<String, Double> metrics(UUID city, String kind) throws SQLException {
    Map<String, Double> result = new TreeMap<>();
    store.query(
        "SELECT id,value FROM society_metric WHERE city=? AND kind=? ORDER BY id",
        r -> {
          result.put(r.getString(1), r.getDouble(2));
          return 0;
        },
        city,
        kind);
    return result;
  }

  private void saveMetrics(UUID city, String kind, Map<String, Double> values) throws SQLException {
    for (var value : values.entrySet())
      store.execute(
          "INSERT INTO society_metric(city,kind,id,value) VALUES(?,?,?,?)",
          city,
          kind,
          value.getKey(),
          value.getValue());
  }

  private static double ratio(double supplied, long residents) {
    return residents == 0 ? 1 : clamp(supplied / residents, 0, 1);
  }

  private static double clamp(double value, double low, double high) {
    return Math.max(low, Math.min(high, value));
  }
}
