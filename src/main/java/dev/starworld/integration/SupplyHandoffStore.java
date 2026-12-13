package dev.starworld.integration;

import dev.starworld.api.StarWorldApi;
import dev.starworld.api.StarWorldApi.SupplyHandoff;
import dev.starworld.persistence.WorldStore;
import java.sql.SQLException;
import java.util.*;

/** City stock and the exact Supply handoff receipt commit in the same transaction. */
public final class SupplyHandoffStore {
  private final WorldStore store;

  public SupplyHandoffStore(WorldStore store) throws SQLException {
    this.store = store;
    store.execute(
        "CREATE TABLE IF NOT EXISTS supply_handoff(operation_id TEXT PRIMARY KEY,actor TEXT NOT"
            + " NULL,city TEXT NOT NULL REFERENCES city_state(id),nation TEXT NOT NULL,purchase_id"
            + " TEXT NOT NULL,supply_depot TEXT NOT NULL,item TEXT NOT NULL,amount INTEGER NOT"
            + " NULL,committed_at INTEGER NOT NULL)");
    store.execute(
        "CREATE TABLE IF NOT EXISTS supply_handoff_source(operation_id TEXT NOT NULL REFERENCES"
            + " supply_handoff(operation_id),ordinal INTEGER NOT NULL,source_order TEXT,item_count"
            + " INTEGER NOT NULL CHECK(item_count>0),PRIMARY KEY(operation_id,ordinal))");
  }

  public Optional<SupplyHandoff> receipt(UUID operation) throws SQLException {
    Optional<SupplyHandoff> receipt =
        store
            .query(
                "SELECT * FROM supply_handoff WHERE operation_id=?",
                r ->
                    new SupplyHandoff(
                        UUID.fromString(r.getString("operation_id")),
                        UUID.fromString(r.getString("actor")),
                        UUID.fromString(r.getString("city")),
                        UUID.fromString(r.getString("nation")),
                        UUID.fromString(r.getString("purchase_id")),
                        r.getString("supply_depot"),
                        r.getString("item"),
                        r.getInt("amount"),
                        r.getLong("committed_at")),
                operation)
            .stream()
            .findFirst();
    if (receipt.isEmpty()) return Optional.empty();
    SupplyHandoff handoff = receipt.get();
    List<StarWorldApi.StockSource> sources =
        store.query(
            "SELECT source_order,item_count FROM supply_handoff_source WHERE operation_id=? ORDER"
                + " BY ordinal",
            r ->
                new StarWorldApi.StockSource(
                    r.getString("source_order") == null
                        ? null
                        : UUID.fromString(r.getString("source_order")),
                    r.getInt("item_count")),
            operation);
    if (sources.isEmpty())
      sources = List.of(new StarWorldApi.StockSource(null, handoff.itemCount()));
    return Optional.of(
        new SupplyHandoff(
            handoff.operationId(),
            handoff.actor(),
            handoff.cityId(),
            handoff.nationId(),
            handoff.purchaseId(),
            handoff.supplyDepotId(),
            handoff.itemId(),
            handoff.itemCount(),
            handoff.committedAt(),
            sources));
  }

  public SupplyHandoff commit(SupplyHandoff requested) throws SQLException {
    return store.tx(
        s -> {
          Optional<SupplyHandoff> previous = receipt(requested.operationId());
          if (previous.isPresent()) return matching(previous.get(), requested);
          if (!store
              .query(
                  "SELECT 1 FROM supply_handoff WHERE purchase_id=?",
                  r -> 1,
                  requested.purchaseId())
              .isEmpty()) throw new IllegalArgumentException("采购单已有城市交货记录，请继续原交货编号");
          if (s.query(
                  "SELECT 1 FROM city_state c JOIN city_authority a ON a.city=c.id"
                      + " WHERE c.id=? AND c.nation=? AND a.active=1",
                  r -> 1,
                  requested.cityId(),
                  requested.nationId())
              .isEmpty()) throw new IllegalArgumentException("城市归属或有效状态已变化，请刷新 StarCore 状态");
          List<StarWorldApi.StockSource> sources =
              s
                  .withdrawStock(requested.cityId(), requested.itemId(), requested.itemCount())
                  .stream()
                  .map(
                      source ->
                          new StarWorldApi.StockSource(
                              source.sourceOrderId(), Math.toIntExact(source.itemCount())))
                  .toList();
          SupplyHandoff committed =
              new SupplyHandoff(
                  requested.operationId(),
                  requested.actor(),
                  requested.cityId(),
                  requested.nationId(),
                  requested.purchaseId(),
                  requested.supplyDepotId(),
                  requested.itemId(),
                  requested.itemCount(),
                  System.currentTimeMillis(),
                  sources);
          s.execute(
              "INSERT INTO"
                  + " supply_handoff(operation_id,actor,city,nation,purchase_id,supply_depot,item,amount,committed_at)"
                  + " VALUES(?,?,?,?,?,?,?,?,?)",
              committed.operationId(),
              committed.actor(),
              committed.cityId(),
              committed.nationId(),
              committed.purchaseId(),
              committed.supplyDepotId(),
              committed.itemId(),
              committed.itemCount(),
              committed.committedAt());
          int ordinal = 0;
          for (StarWorldApi.StockSource source : sources)
            s.execute(
                "INSERT INTO supply_handoff_source(operation_id,ordinal,source_order,item_count)"
                    + " VALUES(?,?,?,?)",
                committed.operationId(),
                ordinal++,
                source.sourceOrderId(),
                source.itemCount());
          s.audit(
              requested.actor().toString(),
              "SUPPLY_HANDOFF "
                  + requested.operationId()
                  + " purchase="
                  + requested.purchaseId()
                  + " "
                  + requested.itemId()
                  + " x"
                  + requested.itemCount());
          return committed;
        });
  }

  public static SupplyHandoff matching(SupplyHandoff receipt, SupplyHandoff request) {
    if (!receipt.operationId().equals(request.operationId())
        || !receipt.actor().equals(request.actor())
        || !receipt.cityId().equals(request.cityId())
        || !receipt.nationId().equals(request.nationId())
        || !receipt.purchaseId().equals(request.purchaseId())
        || !receipt.supplyDepotId().equals(request.supplyDepotId())
        || !receipt.itemId().equals(request.itemId())
        || receipt.itemCount() != request.itemCount())
      throw new IllegalArgumentException("军需交货编号已经用于其他完整请求");
    return receipt;
  }
}
