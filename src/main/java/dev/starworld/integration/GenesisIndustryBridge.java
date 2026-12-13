package dev.starworld.integration;

import dev.starworld.domain.WorldState.Site;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Reads immutable summaries of real, currently working Genesis processors on Paper's main thread.
 */
public final class GenesisIndustryBridge {
  private static final String API = "dev.stargenesis.paper.api.PhysicalIndustryService";
  private final JavaPlugin owner;

  public GenesisIndustryBridge(JavaPlugin owner) {
    this.owner = Objects.requireNonNull(owner, "owner");
  }

  public List<Processor> workingProcessors() {
    if (!owner.getServer().isPrimaryThread())
      throw new IllegalStateException("Genesis设备状态必须在Paper主线程读取");
    Plugin genesis = owner.getServer().getPluginManager().getPlugin("StarGenesis");
    if (genesis == null || !genesis.isEnabled()) return List.of();
    try {
      ClassLoader loader = genesis.getClass().getClassLoader();
      Class<?> serviceType = Class.forName(API, true, loader);
      Object service = owner.getServer().getServicesManager().load(serviceType);
      if (service == null) return List.of();
      Object raw = serviceType.getMethod("workingProcessors").invoke(service);
      if (!(raw instanceof List<?> values)) return List.of();
      Class<?> processorType = Class.forName(API + "$Processor", true, loader);
      List<Processor> result = new ArrayList<>(values.size());
      for (Object value : values) {
        if (value == null || !processorType.isInstance(value)) continue;
        UUID machineId = uuid(processorType, value, "machineId");
        UUID ownerId = uuid(processorType, value, "ownerId");
        UUID worldId = uuid(processorType, value, "worldId");
        World world = owner.getServer().getWorld(worldId);
        if (world == null) continue;
        int x = ((Number) read(processorType, value, "x")).intValue();
        int y = ((Number) read(processorType, value, "y")).intValue();
        int z = ((Number) read(processorType, value, "z")).intValue();
        String kind = (String) read(processorType, value, "kind");
        result.add(
            new Processor(machineId, ownerId, new Site(worldId, world.getName(), x, y, z), kind));
      }
      return List.copyOf(result);
    } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
      Throwable cause =
          unavailable instanceof InvocationTargetException invocation
                  && invocation.getCause() != null
              ? invocation.getCause()
              : unavailable;
      owner.getLogger().fine("Genesis industry read unavailable: " + cause.getMessage());
      return List.of();
    }
  }

  private static UUID uuid(Class<?> type, Object value, String name)
      throws ReflectiveOperationException {
    return (UUID) read(type, value, name);
  }

  private static Object read(Class<?> type, Object value, String name)
      throws ReflectiveOperationException {
    Method accessor = type.getMethod(name);
    return accessor.invoke(value);
  }

  public record Processor(UUID machineId, UUID ownerId, Site site, String kind) {
    public Processor {
      Objects.requireNonNull(machineId, "machineId");
      Objects.requireNonNull(ownerId, "ownerId");
      Objects.requireNonNull(site, "site");
      Objects.requireNonNull(kind, "kind");
    }
  }
}
