package dev.starworld.military;

import dev.starworld.integration.MilitarySupplyPort.Kind;
import java.io.File;
import java.nio.file.Files;
import java.util.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

public record MilitaryDefinitions(int plansPerCity,int batchSize,int maximumBatches,int maximumUnits,
                                  int minimumInterval,int maximumInterval,Map<Kind,Map<String,Long>> costPerUnit) {
    public MilitaryDefinitions {
        if(plansPerCity<1||plansPerCity>100||batchSize<1||batchSize>20||maximumBatches<1||maximumBatches>100
                ||maximumUnits<1||maximumUnits>100||minimumInterval<1||maximumInterval<minimumInterval||maximumInterval>1000)
            throw new IllegalArgumentException("Invalid military limits");
        Map<Kind,Map<String,Long>> copy=new EnumMap<>(Kind.class);costPerUnit.forEach((k,v)->copy.put(k,cost(v)));
        if(!copy.keySet().equals(EnumSet.allOf(Kind.class)))throw new IllegalArgumentException("Both army and siege costs are required");costPerUnit=Map.copyOf(copy);
    }
    public Map<String,Long> cost(Kind kind,int units) {if(units<1||units>maximumUnits)throw new IllegalArgumentException("补给数量超限");Map<String,Long> result=new TreeMap<>();costPerUnit.get(kind).forEach((id,count)->result.put(id,Math.multiplyExact(count,units)));return Map.copyOf(result);}
    public Set<String> itemIds() {Set<String> ids=new HashSet<>();costPerUnit.values().forEach(v->ids.addAll(v.keySet()));return Set.copyOf(ids);}
    public static Map<String,Long> cost(Map<String,Long> source) {
        if(source.isEmpty()||source.size()>16)throw new IllegalArgumentException("Military inputs must be bounded physical goods");
        source.forEach((id,count)->{if(id==null||id.length()>160||!id.matches("[a-z0-9._-]+:[a-z0-9/._-]+")||count==null||count<1||count>1_000_000)throw new IllegalArgumentException("Invalid military input");});return Map.copyOf(source);
    }
    public static MilitaryDefinitions defaults() {return new MilitaryDefinitions(32,10,100,20,2,240,Map.of(Kind.ARMY,Map.of("minecraft:bread",1L),Kind.SIEGE,Map.of("minecraft:arrow",2L,"minecraft:iron_ingot",1L)));}
    public static MilitaryDefinitions load(File file)throws Exception {
        YamlConfiguration yaml=new YamlConfiguration();yaml.options().pathSeparator('\u001f');yaml.load(file);
        keys(yaml,Set.of("military-version","limits","cost-per-unit"));if(number(yaml,"military-version")!=1)throw new IllegalArgumentException("Unsupported military version");
        var limits=section(yaml,"limits");keys(limits,Set.of("plans-per-city","batch-size","maximum-batches","maximum-units","minimum-interval","maximum-interval"));
        var inputs=section(yaml,"cost-per-unit");keys(inputs,Set.of("army","siege"));Map<Kind,Map<String,Long>> costs=new EnumMap<>(Kind.class);
        for(Kind kind:Kind.values()){var s=section(inputs,kind.name().toLowerCase(Locale.ROOT));Map<String,Long> values=new TreeMap<>();for(String id:s.getKeys(false))values.put(id,(long)number(s,id));costs.put(kind,values);}
        return new MilitaryDefinitions(number(limits,"plans-per-city"),number(limits,"batch-size"),number(limits,"maximum-batches"),number(limits,"maximum-units"),number(limits,"minimum-interval"),number(limits,"maximum-interval"),costs);
    }
    public static void writeDefaults(File file)throws Exception {if(file.exists())return;Files.createDirectories(file.toPath().getParent());try(var input=MilitaryDefinitions.class.getResourceAsStream("/military.yml")){if(input==null)throw new IllegalStateException("Missing military defaults");Files.copy(input,file.toPath());}}
    private static ConfigurationSection section(ConfigurationSection s,String key) {var result=s.getConfigurationSection(key);if(result==null)throw new IllegalArgumentException("Missing military section "+key);return result;}
    private static void keys(ConfigurationSection s,Set<String> names) {if(!s.getKeys(false).equals(names))throw new IllegalArgumentException("Unknown or missing military configuration fields");}
    private static int number(ConfigurationSection s,String key) {Object v=s.get(key);if(!(v instanceof Number n)||!Double.isFinite(n.doubleValue())||n.doubleValue()!=n.intValue())throw new IllegalArgumentException("Expected whole military number "+key);return n.intValue();}
}
