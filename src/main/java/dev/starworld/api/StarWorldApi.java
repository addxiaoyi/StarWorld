package dev.starworld.api;

import dev.starworld.domain.Definitions;
import dev.starworld.domain.WorldState.CityView;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Registered through Bukkit ServicesManager. No Bukkit objects in asynchronous results. */
public interface StarWorldApi {
  String version();

  /** Read-only identity and maintenance assignment for one logistics node. */
  default Optional<dev.starworld.logistics.LogisticsState.Node> logisticsNode(UUID nodeId)
      throws java.sql.SQLException {
    return Optional.empty();
  }

  Definitions definitions();

  CompletableFuture<Optional<CityView>> city(UUID cityId);

  record StockSource(UUID sourceOrderId, int itemCount) {
    public StockSource {
      if (itemCount < 1) throw new IllegalArgumentException("Invalid city stock source amount");
    }
  }

  record SupplyHandoff(
      UUID operationId,
      UUID actor,
      UUID cityId,
      UUID nationId,
      UUID purchaseId,
      String supplyDepotId,
      String itemId,
      int itemCount,
      long committedAt,
      List<StockSource> sources) {
    public SupplyHandoff(
        UUID operationId,
        UUID actor,
        UUID cityId,
        UUID nationId,
        UUID purchaseId,
        String supplyDepotId,
        String itemId,
        int itemCount,
        long committedAt) {
      this(
          operationId,
          actor,
          cityId,
          nationId,
          purchaseId,
          supplyDepotId,
          itemId,
          itemCount,
          committedAt,
          List.of(new StockSource(null, itemCount)));
    }

    public SupplyHandoff {
      Objects.requireNonNull(operationId);
      Objects.requireNonNull(actor);
      Objects.requireNonNull(cityId);
      Objects.requireNonNull(nationId);
      Objects.requireNonNull(purchaseId);
      Objects.requireNonNull(supplyDepotId);
      Objects.requireNonNull(itemId);
      sources = List.copyOf(sources);
      if (supplyDepotId.isBlank()
          || supplyDepotId.length() > 160
          || !itemId.matches("minecraft:[a-z0-9_]+")
          || itemCount < 1
          || itemCount > 2304
          || committedAt < 0
          || sources.stream().mapToInt(StockSource::itemCount).sum() != itemCount)
        throw new IllegalArgumentException("Invalid city supply handoff");
    }
  }

  default CompletableFuture<SupplyHandoff> handoffToSupply(
      UUID operationId,
      UUID actor,
      UUID cityId,
      UUID expectedNationId,
      UUID purchaseId,
      String supplyDepotId,
      String itemId,
      int itemCount) {
    return CompletableFuture.failedFuture(
        new UnsupportedOperationException("City Supply handoffs are unavailable"));
  }

  default CompletableFuture<Optional<SupplyHandoff>> supplyHandoff(UUID operationId) {
    return CompletableFuture.completedFuture(Optional.empty());
  }

  /** Latest committed population, occupation, actual facility and service results. */
  default CompletableFuture<Optional<dev.starworld.society.SocietyState.View>> society(
      UUID cityId) {
    return CompletableFuture.completedFuture(Optional.empty());
  }

  /** Actual resident transfers between registered cities, newest first, at most 50 entries. */
  default CompletableFuture<List<dev.starworld.society.SocietyState.Migration>> migrations(
      UUID cityId) {
    return CompletableFuture.completedFuture(List.of());
  }

  /** Contiguous, frozen population outcomes; synchronous storage access for history consumers. */
  default Optional<dev.starworld.society.SocietyHistory.Page> societyHistoryAfter(
      long sequence, int limit) throws java.sql.SQLException {
    return Optional.empty();
  }

  /** Contiguous, frozen public works outcomes; synchronous storage access for history consumers. */
  default Optional<dev.starworld.works.PublicWorksHistory.Page> publicWorksHistoryAfter(
      long sequence, int limit) throws java.sql.SQLException {
    return Optional.empty();
  }

  /**
   * Contiguous, frozen logistics order outcomes; synchronous storage access for history consumers.
   */
  default Optional<dev.starworld.logistics.LogisticsHistory.Page> logisticsHistoryAfter(
      long sequence, int limit) throws java.sql.SQLException {
    return Optional.empty();
  }

  /** Original ordered commits for one logistics order, including its offer and completion. */
  default Optional<List<dev.starworld.logistics.LogisticsHistory.Commit>> logisticsOrderHistory(
      UUID orderId) throws java.sql.SQLException {
    return Optional.empty();
  }

  /** Contiguous committed maintenance outcomes across every logistics node. */
  default Optional<dev.starworld.logistics.LogisticsHistory.MaintenanceHistoryPage>
      logisticsNodeMaintenanceHistoryAfter(long sequence, int limit) throws java.sql.SQLException {
    return Optional.empty();
  }

  /** Paid maintenance periods for one owned logistics node, read after an exclusive cursor. */
  default Optional<dev.starworld.logistics.LogisticsHistory.MaintenancePage>
      logisticsNodeMaintenanceAfter(UUID nodeId, long sequence, int limit)
          throws java.sql.SQLException {
    return Optional.empty();
  }

  /**
   * Original committed completion event for a project, independent of the bounded display history.
   */
  default CompletableFuture<Optional<dev.starworld.works.PublicWorksHistory.Commit>>
      publicWorksCompletion(UUID projectId) {
    return CompletableFuture.completedFuture(Optional.empty());
  }

  /** Original committed start event for a project, including its initiating player. */
  default CompletableFuture<Optional<dev.starworld.works.PublicWorksHistory.Commit>>
      publicWorksStart(UUID projectId) {
    return CompletableFuture.completedFuture(Optional.empty());
  }

  /** Paid, committed maintenance periods for a project after a source cursor. */
  default CompletableFuture<Optional<dev.starworld.works.PublicWorksHistory.Page>>
      publicWorksOperationsAfter(
          UUID projectId, long sequence, long committedAfter, long committedThrough, int limit) {
    return CompletableFuture.completedFuture(Optional.empty());
  }

  /** Construction steps after a project cursor; the final completed event counts as one step. */
  default CompletableFuture<Optional<dev.starworld.works.PublicWorksHistory.Page>>
      publicWorksConstructionsAfter(
          UUID projectId, long sequence, long committedAfter, long committedThrough, int limit) {
    return CompletableFuture.completedFuture(Optional.empty());
  }

  Map<String, String> integrationStatus();

  record ClimateExposure(
      UUID buildingId,
      String buildingType,
      String worldName,
      String weatherId,
      boolean controlledByNation,
      boolean irrigationOperating,
      Map<String, Double> recipeFactors) {
    public ClimateExposure {
      Objects.requireNonNull(buildingId);
      Objects.requireNonNull(buildingType);
      Objects.requireNonNull(worldName);
      weatherId = weatherId == null ? "unknown" : weatherId;
      recipeFactors = Map.copyOf(recipeFactors);
    }
  }

  record ClimateReport(UUID cityId, UUID nationId, List<ClimateExposure> exposures) {
    public ClimateReport {
      Objects.requireNonNull(cityId);
      Objects.requireNonNull(nationId);
      exposures = List.copyOf(exposures);
      if (exposures.size() > 64) throw new IllegalArgumentException("Too many climate exposures");
    }
  }

  /**
   * Per-world StarCore weather projected onto verified city recipes; irrigation reflects its last
   * settled paid period. Querying never advances production.
   */
  default CompletableFuture<Optional<ClimateReport>> climate(UUID cityId) {
    return CompletableFuture.completedFuture(Optional.empty());
  }

  default CompletableFuture<Optional<dev.starworld.evolution.EvolutionState.Profile>> development(
      UUID cityId) {
    return CompletableFuture.completedFuture(Optional.empty());
  }

  default CompletableFuture<List<dev.starworld.evolution.EvolutionState.Culture>> culture(
      UUID cityId) {
    return CompletableFuture.completedFuture(List.of());
  }

  default CompletableFuture<Optional<dev.starworld.life.LifeState.LifeView>> life(UUID cityId) {
    return CompletableFuture.completedFuture(Optional.empty());
  }

  /**
   * Exact committed contribution credit; never drains culture or exposes the acting player's
   * identity.
   */
  default CompletableFuture<Optional<dev.starworld.life.LifeState.EvolutionCredit>>
      lifeEvolutionCredit(UUID actionId) {
    return CompletableFuture.completedFuture(Optional.empty());
  }

  default CompletableFuture<List<dev.starworld.logistics.LogisticsState.Route>> routes(
      UUID cityId, int limit, int offset) {
    return CompletableFuture.completedFuture(List.of());
  }

  default CompletableFuture<List<dev.starworld.logistics.LogisticsState.RoutePlan>> routePlans(
      UUID originCity,
      UUID targetCity,
      dev.starworld.logistics.LogisticsState.Mode mode,
      int limit,
      int offset) {
    return CompletableFuture.completedFuture(List.of());
  }

  default CompletableFuture<List<dev.starworld.logistics.LogisticsState.Order>> orders(
      UUID cityId, int limit, int offset) {
    return CompletableFuture.completedFuture(List.of());
  }

  default CompletableFuture<Optional<dev.starworld.evolution.EvolutionState.Readiness>> readiness(
      UUID cityId) {
    return CompletableFuture.completedFuture(Optional.empty());
  }

  default CompletableFuture<Optional<dev.starworld.evolution.NationalEvolution.NationDevelopment>>
      nationDevelopment(UUID nationId) {
    return CompletableFuture.completedFuture(Optional.empty());
  }

  default CompletableFuture<Optional<dev.starworld.evolution.RegionAtlas.Page>> regions(
      UUID cityId, String after, int limit) {
    return CompletableFuture.completedFuture(Optional.empty());
  }

  default CompletableFuture<Optional<dev.starworld.evolution.RegionAtlas.Summary>> geography(
      UUID cityId) {
    return CompletableFuture.completedFuture(Optional.empty());
  }

  /**
   * Four-neighbor groups of current-nation registered regions, without moving any original reserve.
   */
  default CompletableFuture<Optional<dev.starworld.evolution.RegionalMap.DistrictReport>> districts(
      UUID cityId) {
    return CompletableFuture.completedFuture(Optional.empty());
  }

  /**
   * Fixed 9 by 5 chunk viewport. Missing cells remain unknown; this call does not inspect Bukkit
   * worlds.
   */
  default CompletableFuture<Optional<dev.starworld.evolution.RegionalMap.View>> regionMap(
      UUID cityId, UUID worldId, int centerChunkX, int centerChunkZ) {
    return CompletableFuture.completedFuture(Optional.empty());
  }

  default CompletableFuture<Optional<dev.starworld.logistics.LogisticsState.TransportStatus>>
      transport(UUID routeId) {
    return CompletableFuture.completedFuture(Optional.empty());
  }

  /**
   * Route identity and persisted current-period counters captured together for trusted consumers.
   */
  default CompletableFuture<Optional<dev.starworld.logistics.LogisticsState.RouteObservation>>
      routeObservation(UUID routeId) {
    return CompletableFuture.completedFuture(Optional.empty());
  }

  default CompletableFuture<List<dev.starworld.market.MarketState.Listing>> marketListings(
      int limit, int offset) {
    return CompletableFuture.completedFuture(List.of());
  }

  default CompletableFuture<List<dev.starworld.market.MarketState.Purchase>> marketPurchases(
      UUID cityId, int limit, int offset) {
    return CompletableFuture.completedFuture(List.of());
  }

  default CompletableFuture<List<dev.starworld.market.MarketState.DeliveryStats>>
      marketDeliveryStats(UUID cityId, String item, int limit, int offset) {
    return CompletableFuture.completedFuture(List.of());
  }

  /**
   * Immutable response receipts only; gameplay requests remain at the authorized player boundary.
   */
  default CompletableFuture<Optional<dev.starworld.disaster.DisasterState.Response>>
      disasterResponse(UUID requestId) {
    return CompletableFuture.completedFuture(Optional.empty());
  }

  default CompletableFuture<List<dev.starworld.disaster.DisasterState.Response>> disasterResponses(
      UUID cityId, int limit, int offset) {
    return CompletableFuture.completedFuture(List.of());
  }

  default CompletableFuture<List<dev.starworld.disaster.DisasterState.History>> disasterHistory(
      UUID cityId, int limit, int offset) {
    return CompletableFuture.completedFuture(List.of());
  }

  default CompletableFuture<List<dev.starworld.works.PublicWorksState.Project>> publicWorks(
      UUID cityId, int limit, int offset) {
    return CompletableFuture.completedFuture(List.of());
  }

  default CompletableFuture<List<dev.starworld.works.PublicWorksState.History>> publicWorksHistory(
      UUID cityId, int limit, int offset) {
    return CompletableFuture.completedFuture(List.of());
  }

  default CompletableFuture<List<dev.starworld.civic.CivicNeedsState.Request>> civicNeeds(
      UUID cityId, int limit, int offset) {
    return CompletableFuture.completedFuture(List.of());
  }

  default CompletableFuture<List<dev.starworld.civic.CivicNeedsState.History>> civicHistory(
      UUID cityId, int limit, int offset) {
    return CompletableFuture.completedFuture(List.of());
  }

  /**
   * Completed receipt snapshot with applied=false; querying never completes a request or claims an
   * action.
   */
  default CompletableFuture<Optional<dev.starworld.civic.CivicNeedsState.Receipt>> civicReceipt(
      UUID requestId) {
    return CompletableFuture.completedFuture(Optional.empty());
  }
}
