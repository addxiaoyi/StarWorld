package dev.starworld.fixture;

import com.google.gson.Gson;
import java.lang.reflect.*;
import java.time.temporal.TemporalAccessor;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** Console-only setup/observation of actual public Core services and real client warehouses. */
final class MilitaryFixture {
    private static final String CORE="dev.starcore.starcore.";
    private final JavaPlugin owner;private final Gson json=new Gson();
    MilitaryFixture(JavaPlugin owner){this.owner=owner;}
    boolean execute(String[] args)throws Exception {
        Player player=Objects.requireNonNull(Bukkit.getPlayerExact(args[1]),"Connected player required");String action=args[0];
        switch(action){
            case "mil-setup"->setup(player,Objects.requireNonNull(Bukkit.getPlayerExact(args[2])),Objects.requireNonNull(Bukkit.getPlayerExact(args[3])));
            case "mil-seed"->{for(Material m:List.of(Material.BREAD,Material.OAK_PLANKS,Material.ARROW,Material.IRON_INGOT))if(!player.getInventory().addItem(new ItemStack(m,128)).isEmpty())throw new IllegalStateException("Seed inventory full");player.saveData();emit(action,player,Map.of("explicitPhysicalTestSeed",Map.of("bread",128,"oak_planks",128,"arrow",128,"iron_ingot",128)));}
            case "mil-create-core"->createCore(player,Objects.requireNonNull(Bukkit.getPlayerExact(args[2])));
            case "mil-snapshot"->snapshot(player);
            case "mil-disrupt","mil-repair"->{Object fields=coreService("war.BattlefieldService");invoke(fields,action.equals("mil-disrupt")?"disruptSupplyLine":"repairSupplyLine",new Class<?>[]{UUID.class},id("line"));snapshot(player);}
            case "mil-lose","mil-retake"->{Object fields=coreService("war.BattlefieldService"),nation=idObject(action.equals("mil-lose")?id("enemy"):id("nation"));invoke(fields,"changeBattlefieldControl",new Class<?>[]{UUID.class,nation.getClass()},id("field"),nation);snapshot(player);}
            case "mil-gap","mil-road-repair"->{player.getWorld().getBlockAt(344,80,8).setType(action.equals("mil-gap")?Material.AIR:Material.STONE,false);emit(action,player,Map.of("gap",action.equals("mil-gap"),"position",List.of(344,80,8)));}
            case "mil-unclaim","mil-reclaim"->{Object nations=coreService("module.nation.NationService");invoke(nations,action.equals("mil-unclaim")?"unclaimCurrentChunk":"claimCurrentChunk",new Class<?>[]{UUID.class,String.class,int.class,int.class},player.getUniqueId(),player.getWorld().getName(),21,0);emit(action,player,Map.of("claimed",action.equals("mil-reclaim"),"chunk",21));}
            case "mil-move","mil-return"->{Object armies=coreService("module.army.ArmyService");invoke(armies,"moveArmy",new Class<?>[]{UUID.class,Location.class},id("army"),new Location(player.getWorld(),action.equals("mil-move")?361.5:360.5,81,8.5));snapshot(player);}
            case "mil-deplete"->{Object armies=coreService("module.army.ArmyService"),army=unwrap(invoke(armies,"getArmy",new Class<?>[]{UUID.class},id("army")));invoke(army,"consumeSupply",new Class<?>[]{int.class},Integer.parseInt(args[2]));Class<?> state=type("StarCore",CORE+"module.army.model.ArmyState");invoke(armies,"setArmyState",new Class<?>[]{UUID.class,state},id("army"),call(army,"state"));snapshot(player);}
            case "mil-attack"->{Object sieges=coreService("module.army.siege.SiegeService"),wall=unwrap(invoke(sieges,"getWall",new Class<?>[]{UUID.class},id("wall")));invoke(sieges,"fireSiege",new Class<?>[]{UUID.class,Location.class},id("siege"),call(wall,"location"));snapshot(player);}
            case "mil-receipt","mil-replay"->receipt(player,args[2],args[3],action.equals("mil-replay"));
            default->throw new IllegalArgumentException("Unknown military fixture action");
        }return true;
    }
    private void setup(Player founder,Player depot,Player enemy)throws Exception {
        Object nations=coreService("module.nation.NationService"),cities=coreService("module.city.CityService");
        Object nation=nation(founder);if(nation==null)nation=invoke(nations,"createNation",new Class<?>[]{UUID.class,String.class,String.class},founder.getUniqueId(),founder.getName(),"SupplyNation");
        Object foe=nation(enemy);if(foe==null)foe=invoke(nations,"createNation",new Class<?>[]{UUID.class,String.class,String.class},enemy.getUniqueId(),enemy.getName(),"SupplyEnemy");Object ownId=call(nation,"id"),enemyId=call(foe,"id");
        if(nation(depot)==null&&!Boolean.TRUE.equals(invoke(nations,"addMember",new Class<?>[]{ownId.getClass(),UUID.class,String.class},ownId,depot.getUniqueId(),depot.getName())))throw new IllegalStateException("Depot membership failed");
        Player[] players={founder,depot,enemy};Object[] owners={ownId,ownId,enemyId};List<Object> created=new ArrayList<>();
        for(int i=0;i<3;i++){
            Player p=players[i];int chunk=20+i*2;Object city=unwrap(invoke(cities,"getPlayerCity",new Class<?>[]{UUID.class},p.getUniqueId()));
            if(city==null){Object result=invoke(cities,"createCity",new Class<?>[]{ownId.getClass(),String.class,UUID.class,Location.class},owners[i],"SupplyCity"+i,p.getUniqueId(),new Location(p.getWorld(),chunk*16+8.5,81,8.5));if(!Boolean.TRUE.equals(call(result,"success")))throw new IllegalStateException(String.valueOf(call(result,"message")));city=call(result,"city");}
            UUID cityId=(UUID)call(city,"id");for(int x=chunk;x<chunk+2;x++){Object old=unwrap(invoke(nations,"claimAt",new Class<?>[]{String.class,int.class,int.class},p.getWorld().getName(),x,0));if(old==null)invoke(nations,"claimCurrentChunk",new Class<?>[]{UUID.class,String.class,int.class,int.class},i==1?founder.getUniqueId():p.getUniqueId(),p.getWorld().getName(),x,0);invoke(cities,"addClaim",new Class<?>[]{UUID.class,String.class,int.class,int.class},cityId,p.getWorld().getName(),x,0);}
            created.add(Map.of("player",p.getName(),"city",cityId,"nation",call(owners[i],"value"),"chunks",List.of(chunk,chunk+1)));p.teleport(new Location(p.getWorld(),chunk*16+8.5,81,6.5));
            remember(i==0?"source":i==1?"depot":"enemyCity",cityId);
        }
        World world=founder.getWorld();for(int x=327;x<=394;x++)for(int z=5;z<=11;z++){world.getBlockAt(x,79,z).setType(Material.STONE,false);world.getBlockAt(x,80,z).setType(Material.STONE,false);for(int y=81;y<=84;y++)world.getBlockAt(x,y,z).setType(Material.AIR,false);}
        remember("nation",(UUID)call(ownId,"value"));remember("enemy",(UUID)call(enemyId,"value"));owner.saveConfig();emit("mil-setup",founder,Map.of("cities",created,"world",world.getUID(),"explicitTerrainBounds",List.of(327,79,5,394,84,11)));
    }
    private void createCore(Player p,Player enemy)throws Exception {
        Object own=idObject(id("nation")),foe=idObject(id("enemy")),treasury=coreService("module.treasury.TreasuryService"),wars=coreService("module.war.WarService");Class<?> nationId=own.getClass();
        invoke(treasury,"deposit",new Class<?>[]{nationId,java.math.BigDecimal.class},own,new java.math.BigDecimal("50000"));
        if(!Boolean.TRUE.equals(invoke(wars,"atWar",new Class<?>[]{nationId,nationId},own,foe))&&!Boolean.TRUE.equals(invoke(wars,"declareWar",new Class<?>[]{nationId,nationId,nationId},own,own,foe)))throw new IllegalStateException("Actual declaration failed");
        Object snapshot=unwrap(invoke(wars,"findActiveWar",new Class<?>[]{nationId,nationId},own,foe));UUID war=(UUID)call(snapshot,"id");Object actual=unwrap(invoke(wars,"getWar",new Class<?>[]{UUID.class},war));
        if(call(actual,"status").toString().equals("PREPARATION")){Object authority=call(wars,"getWarServiceImpl");invoke(authority,"startWar",new Class<?>[]{UUID.class,nationId},war,own);}
        Object fields=coreService("war.BattlefieldService");Location start=new Location(p.getWorld(),328.5,81,8.5),end=new Location(p.getWorld(),360.5,81,8.5);
        Object field=invoke(fields,"createBattlefield",new Class<?>[]{UUID.class,String.class,Location.class,int.class,nationId},war,"Supply field",end,96,own);UUID fieldId=(UUID)call(field,"id");
        Object line=invoke(fields,"createSupplyLine",new Class<?>[]{UUID.class,UUID.class,String.class,Location.class,Location.class,int.class},war,fieldId,"Physical supply corridor",start,end,100);
        Object armies=coreService("module.army.ArmyService");Class<?> armyType=type("StarCore",CORE+"module.army.model.ArmyType");Object army=invoke(armies,"createArmy",new Class<?>[]{UUID.class,armyType,int.class,Location.class},id("nation"),enumeration(armyType,"INFANTRY"),10,end);
        invoke(army,"consumeSupply",new Class<?>[]{int.class},60);Class<?> armyState=type("StarCore",CORE+"module.army.model.ArmyState");invoke(armies,"setArmyState",new Class<?>[]{UUID.class,armyState},call(army,"id"),call(army,"state"));
        Object sieges=coreService("module.army.siege.SiegeService");Class<?> siegeType=type("StarCore",CORE+"module.army.siege.model.SiegeType"),wallType=type("StarCore",CORE+"module.army.siege.model.WallType");
        Object siege=invoke(sieges,"createSiege",new Class<?>[]{UUID.class,siegeType,int.class,Location.class},id("nation"),enumeration(siegeType,"BALLISTA"),10,end);UUID siegeId=(UUID)call(siege,"id");invoke(sieges,"deploySiege",new Class<?>[]{UUID.class,Location.class},siegeId,end);
        // The upstream API exposes explicit deployment completion; this fixture seeds a ready unit.
        call(siege,"completeDeployment");invoke(siege,"useAmmunition",new Class<?>[]{int.class},60);
        Object wall=invoke(sieges,"createWall",new Class<?>[]{Location.class,UUID.class,wallType},new Location(p.getWorld(),392.5,81,8.5),id("enemy"),enumeration(wallType,"IRON_WALL"));UUID wallId=(UUID)call(wall,"id");invoke(sieges,"startSiege",new Class<?>[]{UUID.class,UUID.class},siegeId,wallId);call(sieges,"saveAll");
        remember("army",(UUID)call(army,"id"));remember("siege",siegeId);remember("wall",wallId);remember("line",(UUID)call(line,"id"));remember("field",fieldId);remember("war",war);owner.saveConfig();
        emit("mil-create-core",p,Map.of("army",id("army"),"siege",siegeId,"wall",wallId,"line",id("line"),"field",fieldId,"war",war,"treasurySeed",50000,"explicitPublicUnitSeed","consumeSupply(60), useAmmunition(60), completeDeployment"));
    }
    private void snapshot(Player p)throws Exception {
        Object runtime=world(),expansion=unwrap(call(runtime,"expansion")),military=call(expansion,"military");Map<String,Object> observed=new LinkedHashMap<>();
        Class<?> contract=type("StarCore",CORE+"module.army.MilitarySupplyService"),kind=type("StarCore",CORE+"module.army.MilitarySupplyService$Kind");Object supplies=coreService("module.army.MilitarySupplyService");
        if(owner.getConfig().contains("military.army")){
            observed.put("army",contract.getMethod("target",kind,UUID.class).invoke(supplies,enumeration(kind,"ARMY"),id("army")));observed.put("siege",contract.getMethod("siegeContext",UUID.class).invoke(supplies,id("siege")));
            observed.put("line",invoke(coreService("war.BattlefieldService"),"supplyContext",new Class<?>[]{UUID.class},id("line")));
        }
        Object treasury=coreService("module.treasury.TreasuryService"),nation=idObject(id("nation"));observed.put("treasury",invoke(treasury,"balance",new Class<?>[]{nation.getClass()},nation));observed.put("period",call(runtime,"currentPeriod"));
        CompletableFuture<?> source=(CompletableFuture<?>)invoke(runtime,"city",new Class<?>[]{UUID.class},id("source")),depot=(CompletableFuture<?>)invoke(runtime,"city",new Class<?>[]{UUID.class},id("depot"));
        CompletableFuture.allOf(source,depot).thenCompose(v->{try{return async(runtime,()->{Map<String,Object> out=new LinkedHashMap<>(observed);out.put("source",source.join());out.put("depot",depot.join());List<?> plans=(List<?>)invoke(military,"plans",new Class<?>[]{UUID.class,int.class},id("source"),0);out.put("plans",plans);List<Object> batches=new ArrayList<>();for(Object plan:plans)batches.addAll((List<?>)invoke(military,"batches",new Class<?>[]{UUID.class},call(plan,"id")));out.put("batches",batches);Object logistics=call(expansion,"logistics");out.put("nodes",invoke(logistics,"cityNodes",new Class<?>[]{UUID.class},id("source")));out.put("depotNodes",invoke(logistics,"cityNodes",new Class<?>[]{UUID.class},id("depot")));out.put("routes",invoke(logistics,"cityRoutes",new Class<?>[]{UUID.class,int.class,int.class},id("source"),20,0));return out;});}catch(Exception failure){return CompletableFuture.failedFuture(failure);}}).whenComplete((value,error)->Bukkit.getScheduler().runTask(owner,()->{if(error!=null)failed(error);else emit("mil-snapshot",p,value);}));
    }
    private void receipt(Player p,String kindName,String transaction,boolean replay)throws Exception {
        Object service=coreService("module.army.MilitarySupplyService");Class<?> contract=type("StarCore",CORE+"module.army.MilitarySupplyService"),kind=type("StarCore",CORE+"module.army.MilitarySupplyService$Kind");Object value=unwrap(contract.getMethod("receipt",kind,String.class).invoke(service,enumeration(kind,kindName.toUpperCase(Locale.ROOT)),transaction));
        if(value==null)throw new IllegalStateException("No committed core receipt");Object before=contract.getMethod("target",kind,UUID.class).invoke(service,enumeration(kind,kindName.toUpperCase(Locale.ROOT)),call(call(value,"request"),"targetId"));
        if(replay)contract.getMethod("deliver",type("StarCore",CORE+"module.army.MilitarySupplyService$Request")).invoke(service,call(value,"request"));
        Object after=contract.getMethod("target",kind,UUID.class).invoke(service,enumeration(kind,kindName.toUpperCase(Locale.ROOT)),call(call(value,"request"),"targetId"));emit(replay?"mil-replay":"mil-receipt",p,Map.of("receipt",value,"before",before,"after",after));
    }
    private Object nation(Player p)throws Exception{return unwrap(invoke(coreService("module.nation.NationService"),"nationOf",new Class<?>[]{UUID.class},p.getUniqueId()));}
    private void remember(String key,UUID value){owner.getConfig().set("military."+key,value.toString());}
    private UUID id(String key){return UUID.fromString(Objects.requireNonNull(owner.getConfig().getString("military."+key),key));}
    private Object idObject(UUID id)throws Exception{return type("StarCore",CORE+"module.nation.model.NationId").getMethod("of",UUID.class).invoke(null,id);}
    private Object world()throws Exception{return service("StarWorld","dev.starworld.api.StarWorldApi");}
    private Object coreService(String suffix)throws Exception{Object api=service("StarCore",CORE+"api.StarCoreApi");return Objects.requireNonNull(unwrap(type("StarCore",CORE+"api.StarCoreApi").getMethod("service",Class.class).invoke(api,type("StarCore",CORE+suffix))),suffix);}
    @FunctionalInterface private interface Read {Object run()throws Exception;}
    @SuppressWarnings("unchecked") private CompletableFuture<Object> async(Object runtime,Read read)throws Exception{Class<?> work=type("StarWorld","dev.starworld.runtime.WorldRuntime$Work");Object proxy=Proxy.newProxyInstance(work.getClassLoader(),new Class<?>[]{work},(ignored,method,args)->{if(method.getName().equals("run"))return read.run();throw new UnsupportedOperationException(method.getName());});return (CompletableFuture<Object>)invoke(runtime,"async",new Class<?>[]{work},proxy);}
    private void emit(String action,Player p,Object value){try{owner.getLogger().info("SW_FIXTURE_MILITARY "+json.toJson(Map.of("schema",1,"action",action,"player",p.getName(),"observed",tree(value))));}catch(Exception failure){failed(failure);}}
    private static Object tree(Object value)throws Exception{if(value==null||value instanceof String||value instanceof Number||value instanceof Boolean)return value;if(value instanceof UUID||value instanceof TemporalAccessor||value instanceof Enum<?>)return value.toString();if(value instanceof Optional<?> o)return tree(o.orElse(null));if(value instanceof Map<?,?> map){Map<String,Object> result=new LinkedHashMap<>();for(var e:map.entrySet())result.put(String.valueOf(e.getKey()),tree(e.getValue()));return result;}if(value instanceof Collection<?> list){List<Object> result=new ArrayList<>();for(Object v:list)result.add(tree(v));return result;}if(value.getClass().isRecord()){Map<String,Object> result=new LinkedHashMap<>();for(RecordComponent c:value.getClass().getRecordComponents())result.put(c.getName(),tree(c.getAccessor().invoke(value)));return result;}return value.toString();}
    private void failed(Throwable failure){owner.getLogger().log(java.util.logging.Level.SEVERE,"SW_FIXTURE_FAILED military",failure);}
    private static Object call(Object target,String name)throws Exception{return invoke(target,name,new Class<?>[0]);}
    private static Object invoke(Object target,String name,Class<?>[] signature,Object...args)throws Exception{return target.getClass().getMethod(name,signature).invoke(target,args);}
    private static Object unwrap(Object value){return ((Optional<?>)value).orElse(null);}
    private static Object enumeration(Class<?> type,String name){return Arrays.stream(type.getEnumConstants()).filter(v->((Enum<?>)v).name().equals(name)).findFirst().orElseThrow();}
    private static Class<?> type(String plugin,String name)throws Exception{return Class.forName(name,true,Objects.requireNonNull(Bukkit.getPluginManager().getPlugin(plugin)).getClass().getClassLoader());}
    private static Object service(String plugin,String name)throws Exception{return Objects.requireNonNull(Bukkit.getServicesManager().load(type(plugin,name)));}
}
