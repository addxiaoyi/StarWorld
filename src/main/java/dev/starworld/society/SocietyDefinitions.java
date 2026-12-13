package dev.starworld.society;

import java.io.File;
import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;

/** Configurable population scale and the services delivered by maintained facilities. */
public record SocietyDefinitions(
    long initialPopulation,
    long baseHousing,
    long maximumPopulation,
    String foodItem,
    long peoplePerFood,
    long peoplePerFeast,
    long residentsPerService,
    long maximumMigration,
    double migrationAdvantage,
    int serviceWindow,
    double taxWeight,
    double warPenalty,
    double profileImpact,
    double minimumProduction,
    double maximumProduction,
    Map<String, FacilityDefinition> facilities,
    Map<String, Map<String, Double>> publicWorks,
    double baseSatisfaction,
    double neutralSatisfaction,
    double commerceAttraction,
    double deliveryServiceLimit,
    Map<String, Double> satisfactionWeights,
    Map<String, Double> taxWeights) {
  public record FacilityDefinition(
      String occupation, long jobs, long housing, Map<String, Double> services) {
    public FacilityDefinition {
      services = Map.copyOf(services);
    }
  }

  public SocietyDefinitions {
    facilities = Map.copyOf(facilities);
    Map<String, Map<String, Double>> works = new TreeMap<>();
    publicWorks.forEach((id, services) -> works.put(id, Map.copyOf(services)));
    publicWorks = Map.copyOf(works);
    satisfactionWeights = Map.copyOf(satisfactionWeights);
    taxWeights = Map.copyOf(taxWeights);
    if (initialPopulation < 0
        || initialPopulation > maximumPopulation
        || maximumPopulation < 1
        || maximumPopulation > 1_000_000
        || baseHousing < 0
        || peoplePerFood < 1
        || peoplePerFeast < 1
        || residentsPerService < 1
        || maximumMigration < 0
        || maximumMigration > maximumPopulation
        || serviceWindow < 1
        || serviceWindow > 1000
        || !Double.isFinite(migrationAdvantage)
        || migrationAdvantage < 0
        || !Double.isFinite(taxWeight)
        || taxWeight < 0
        || !Double.isFinite(warPenalty)
        || warPenalty < 0
        || !Double.isFinite(profileImpact)
        || profileImpact < 0
        || !Double.isFinite(minimumProduction)
        || !Double.isFinite(maximumProduction)
        || minimumProduction < 0
        || maximumProduction > 10
        || minimumProduction > maximumProduction)
      throw new IllegalArgumentException("Invalid society settings");
    facilities.forEach(
        (id, f) -> {
          if (f.jobs() < 0 || f.housing() < 0)
            throw new IllegalArgumentException("Invalid facility population capacity: " + id);
        });
    if (!Double.isFinite(baseSatisfaction)
        || !Double.isFinite(neutralSatisfaction)
        || neutralSatisfaction <= 0
        || neutralSatisfaction >= 100
        || !Double.isFinite(commerceAttraction)
        || commerceAttraction < 0
        || !Double.isFinite(deliveryServiceLimit)
        || deliveryServiceLimit < 0)
      throw new IllegalArgumentException("Invalid society score settings");
    for (var values : List.of(satisfactionWeights, taxWeights))
      for (double value : values.values())
        if (!Double.isFinite(value) || value < 0)
          throw new IllegalArgumentException("Society weights must be finite and nonnegative");
    for (var facility : facilities.values())
      for (double value : facility.services().values())
        if (!Double.isFinite(value) || value < 0)
          throw new IllegalArgumentException("Invalid facility service capacity");
    for (var values : publicWorks.values())
      for (double value : values.values())
        if (!Double.isFinite(value) || value < 0)
          throw new IllegalArgumentException("Invalid public works service capacity");
  }

  public static SocietyDefinitions load(File file) throws Exception {
    YamlConfiguration y = new YamlConfiguration();
    y.load(file);
    Map<String, FacilityDefinition> facilities = new LinkedHashMap<>();
    var section = y.getConfigurationSection("facilities");
    if (section != null)
      for (String type : section.getKeys(false)) {
        var s = section.getConfigurationSection(type);
        Map<String, Double> services = new TreeMap<>();
        var configured = s.getConfigurationSection("services");
        if (configured != null)
          for (String service : configured.getKeys(false))
            services.put(service, configured.getDouble(service));
        facilities.put(
            type,
            new FacilityDefinition(
                s.getString("occupation", "services"),
                s.getLong("jobs", 0),
                s.getLong("housing", 0),
                services));
      }
    Map<String, Map<String, Double>> works = new TreeMap<>();
    var worksSection = y.getConfigurationSection("public-works");
    if (worksSection != null)
      for (String id : worksSection.getKeys(false)) {
        Map<String, Double> services = new TreeMap<>();
        var configured = worksSection.getConfigurationSection(id);
        for (String service : configured.getKeys(false))
          services.put(service, configured.getDouble(service));
        works.put(id, Map.copyOf(services));
      }
    return new SocietyDefinitions(
        y.getLong("population.initial", 24),
        y.getLong("population.base-housing", 32),
        y.getLong("population.maximum", 100000),
        y.getString("food.item", "minecraft:bread"),
        y.getLong("food.people-per-item", 20),
        y.getLong("food.people-per-feast", 20),
        y.getLong("services.residents-per-point", 24),
        y.getLong("migration.maximum-per-period", 4),
        y.getDouble("migration.minimum-advantage", 8),
        y.getInt("services.receipt-window-periods", 6),
        y.getDouble("effects.tax-weight", 25),
        y.getDouble("effects.war-penalty", 15),
        y.getDouble("effects.profile-impact", 2),
        y.getDouble("effects.minimum-production", 0.85),
        y.getDouble("effects.maximum-production", 1.10),
        facilities,
        works,
        y.getDouble("satisfaction.base", 25),
        y.getDouble("satisfaction.neutral", 50),
        y.getDouble("migration.commerce-attraction", 10),
        y.getDouble("services.delivery-service-limit", 4),
        weights(
            y,
            "satisfaction.weights",
            Map.of(
                "food",
                20.0,
                "employment",
                15.0,
                "housing",
                10.0,
                "water",
                5.0,
                "health",
                5.0,
                "culture",
                5.0,
                "furniture",
                5.0,
                "transport",
                5.0,
                "security",
                5.0)),
        weights(y, "effects.tax-weights", Map.of("income", 1.0, "business", 0.5, "tariff", 0.25)));
  }

  private static Map<String, Double> weights(
      YamlConfiguration y, String path, Map<String, Double> defaults) {
    var configured = y.getConfigurationSection(path);
    if (configured == null) return defaults;
    Map<String, Double> result = new TreeMap<>();
    for (String id : configured.getKeys(false)) result.put(id, configured.getDouble(id));
    return result;
  }

  public static void writeDefaults(File file) throws Exception {
    if (file.exists()) return;
    try (var in =
        Objects.requireNonNull(SocietyDefinitions.class.getResourceAsStream("/society.yml"))) {
      java.nio.file.Files.copy(in, file.toPath());
    }
  }
}
