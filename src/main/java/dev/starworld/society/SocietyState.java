package dev.starworld.society;

import java.util.*;

/** Aggregate residents and committed city services, expressed without server objects. */
public final class SocietyState {
  private SocietyState() {}

  public record Facility(String type, long maintainedLevels, long productiveLevels) {}

  public record Occupation(String id, long jobs, long employed) {}

  public record View(
      UUID cityId,
      UUID nationId,
      long period,
      long population,
      long housing,
      long foodRequired,
      long foodConsumed,
      long foodServedByFeasts,
      double satisfaction,
      double attractiveness,
      boolean atWar,
      boolean taxKnown,
      double taxPressure,
      long netMigration,
      Map<String, Occupation> occupations,
      Map<String, Double> services,
      Map<String, Double> demands,
      List<Facility> facilities,
      Optional<String> publicWorks) {
    public View {
      occupations = Map.copyOf(occupations);
      services = Map.copyOf(services);
      demands = Map.copyOf(demands);
      facilities = List.copyOf(facilities);
      publicWorks = Objects.requireNonNull(publicWorks);
    }

    public long employed() {
      return occupations.values().stream().mapToLong(Occupation::employed).sum();
    }

    public long jobs() {
      return occupations.values().stream().mapToLong(Occupation::jobs).sum();
    }

    public long unemployed() {
      return population - employed();
    }
  }

  public record Migration(UUID fromCity, UUID toCity, long period, long residents) {}
}
