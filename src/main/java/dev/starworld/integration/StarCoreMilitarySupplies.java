package dev.starworld.integration;

import dev.starworld.domain.WorldState.Site;
import java.lang.reflect.*;
import java.util.*;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/** Uses declared public contracts; an inaccessible implementation class is never inspected. */
public final class StarCoreMilitarySupplies implements MilitarySupplyPort {
    private static final String BASE="dev.starcore.starcore.", CONTRACT="module.army.MilitarySupplyService";
    private final JavaPlugin owner;
    public StarCoreMilitarySupplies(JavaPlugin owner) { this.owner=Objects.requireNonNull(owner); }
    @Override public Optional<Target> target(Kind kind, UUID id) {
        try { Access a=access(CONTRACT); return optional(a.call("target",new Class<?>[]{a.type(CONTRACT+"$Kind"),UUID.class},a.kind(kind),id)).map(v->{Target result=target(a,v);if(result.kind()!=kind||!result.id().equals(id))throw new IllegalStateException("核心补给目标查询身份不符");return result;}); }
        catch (ReflectiveOperationException|RuntimeException|LinkageError failure) { throw unavailable(failure); }
    }
    @Override public Optional<SiegeContext> siegeContext(UUID id) {
        try { Access a=access(CONTRACT); return optional(a.call("siegeContext",new Class<?>[]{UUID.class},id)).map(v->{
            try { Class<?> t=a.type(CONTRACT+"$SiegeContext"); Optional<Wall> wall=optional(get(t,v,"wall")).map(w->wall(a,w));
                SiegeContext result=new SiegeContext(target(a,get(t,v,"unit")),(boolean)get(t,v,"deployed"),wall);if(!result.unit().id().equals(id))throw new IllegalStateException("核心围城目标查询身份不符");return result;
            } catch (ReflectiveOperationException failure) { throw unavailable(failure); }
        }); } catch (ReflectiveOperationException|RuntimeException|LinkageError failure) { throw unavailable(failure); }
    }
    @Override public Optional<Line> line(UUID id) {
        try { Access a=access("war.BattlefieldService"); return optional(a.call("supplyContext",new Class<?>[]{UUID.class},id)).map(v->{
            try { Class<?> t=a.type("war.SupplyContextSnapshot");if(!id.equals(get(t,v,"lineId")))throw new IllegalStateException("核心补给线查询身份不符");return new Line((int)get(t,v,"schema"),(UUID)get(t,v,"lineId"),(UUID)get(t,v,"warId"),(UUID)get(t,v,"battlefieldId"),(long)get(t,v,"capturedAt"),
                point(a,get(t,v,"start")),point(a,get(t,v,"end")),(int)get(t,v,"capacity"),(int)get(t,v,"stock"),(double)get(t,v,"efficiency"),(String)get(t,v,"lineStatus"),(boolean)get(t,v,"disrupted"),
                point(a,get(t,v,"battlefieldCenter")),(int)get(t,v,"battlefieldRadius"),a.uuidNullable(get(t,v,"controller")),(boolean)get(t,v,"combatAllowed"),nations(a,get(t,v,"attackers")),nations(a,get(t,v,"defenders")));
            } catch (ReflectiveOperationException failure) { throw unavailable(failure); }
        }); } catch (ReflectiveOperationException|RuntimeException|LinkageError failure) { throw unavailable(failure); }
    }
    @Override public Optional<Receipt> receipt(Kind kind,String id) {
        try { return receipt(access(CONTRACT),kind,id); } catch (ReflectiveOperationException|RuntimeException|LinkageError failure) { throw unavailable(failure); }
    }
    @Override public Receipt deliver(Request request) { return submit(request,"deliver"); }
    @Override public Receipt cancel(Request request) { return submit(request,"cancel"); }
    private Receipt submit(Request request,String method) {
        try { Access a=access(CONTRACT); Class<?> type=a.type(CONTRACT+"$Request"); Object payload=type.getConstructor(String.class,UUID.class,a.idType(),UUID.class,UUID.class,a.type(CONTRACT+"$Kind"),UUID.class,long.class,a.type(CONTRACT+"$Position"),int.class,String.class)
                    .newInstance(request.transactionId(),request.actor(),a.id(request.nation()),request.sourceCity(),request.depotCity(),a.kind(request.kind()),request.targetId(),request.targetCreatedAt(),position(a,request.destination()),request.units(),request.description());
            Receipt returned=readReceipt(a,a.call(method,new Class<?>[]{type},payload));
            Receipt saved=receipt(a,request.kind(),request.transactionId()).orElseThrow(()->new IllegalStateException("核心尚无持久补给回执"));
            if (!saved.request().equals(request)||!saved.equals(returned)) throw new IllegalStateException("核心补给回执与冻结请求不符");
            return saved;
        } catch (ReflectiveOperationException|RuntimeException|LinkageError failure) { throw unavailable(failure); }
    }
    private Optional<Receipt> receipt(Access a,Kind kind,String id)throws ReflectiveOperationException {
        Optional<Receipt> receipt=optional(a.call("receipt",new Class<?>[]{a.type(CONTRACT+"$Kind"),String.class},a.kind(kind),id)).map(v->readReceipt(a,v));
        if(receipt.isPresent()&&(!receipt.get().request().transactionId().equals(id)||receipt.get().request().kind()!=kind))throw new IllegalStateException("核心补给查询回执身份不符");
        return receipt;
    }
    private Target target(Access a,Object value) {
        try { Class<?> t=a.type(CONTRACT+"$Target"); return new Target(Kind.valueOf(get(t,value,"kind").toString()),(UUID)get(t,value,"id"),a.uuid(get(t,value,"nation")),(long)get(t,value,"createdAt"),site(a,get(t,value,"position")),(int)get(t,value,"stock"),(int)get(t,value,"capacity"),(String)get(t,value,"state")); }
        catch (ReflectiveOperationException failure) { throw unavailable(failure); }
    }
    private Wall wall(Access a,Object value) {
        try { Class<?> t=a.type(CONTRACT+"$Wall"); return new Wall((UUID)get(t,value,"id"),a.uuid(get(t,value,"nation")),site(a,get(t,value,"position")),(int)get(t,value,"health"),(int)get(t,value,"maximumHealth"),(boolean)get(t,value,"underSiege")); }
        catch (ReflectiveOperationException failure) { throw unavailable(failure); }
    }
    private Receipt readReceipt(Access a,Object value) {
        try { Class<?> t=a.type(CONTRACT+"$Receipt"),q=a.type(CONTRACT+"$Request"); Object r=get(t,value,"request");
            Request request=new Request((String)get(q,r,"transactionId"),(UUID)get(q,r,"actor"),a.uuid(get(q,r,"nation")),(UUID)get(q,r,"sourceCity"),(UUID)get(q,r,"depotCity"),Kind.valueOf(get(q,r,"kind").toString()),(UUID)get(q,r,"targetId"),(long)get(q,r,"targetCreatedAt"),site(a,get(q,r,"destination")),(int)get(q,r,"units"),(String)get(q,r,"description"));
            return new Receipt(request,Outcome.valueOf(get(t,value,"outcome").toString()),(int)get(t,value,"before"),(int)get(t,value,"after"),(long)get(t,value,"committedAt"));
        } catch (ReflectiveOperationException failure) { throw unavailable(failure); }
    }
    private Site site(Access a,Object value)throws ReflectiveOperationException { Class<?> t=a.type(CONTRACT+"$Position");return new Site((UUID)get(t,value,"worldId"),(String)get(t,value,"worldName"),(int)get(t,value,"x"),(int)get(t,value,"y"),(int)get(t,value,"z")); }
    private Object position(Access a,Site p)throws ReflectiveOperationException { return a.type(CONTRACT+"$Position").getConstructor(UUID.class,String.class,int.class,int.class,int.class).newInstance(p.worldId(),p.worldName(),p.x(),p.y(),p.z()); }
    private Point point(Access a,Object value)throws ReflectiveOperationException { Class<?> t=a.type("war.SupplyContextSnapshot$Site");return new Point((UUID)get(t,value,"worldId"),(String)get(t,value,"worldName"),(double)get(t,value,"x"),(double)get(t,value,"y"),(double)get(t,value,"z")); }
    private Set<UUID> nations(Access a,Object value)throws ReflectiveOperationException { if(!(value instanceof Set<?> set)||set.size()>64)throw new IllegalStateException("核心战场阵营数量超限");Set<UUID> ids=new HashSet<>();for(Object id:set)if(!ids.add(a.uuid(id)))throw new IllegalStateException("核心战场国家重复");return Set.copyOf(ids); }
    @Override public String status() { try { access(CONTRACT); return "实物军需回执可用；/sw supply"; } catch(ReflectiveOperationException|RuntimeException|LinkageError failure) { return "军需暂停：等待核心 MilitarySupplyService"; } }
    private Access access(String service)throws ReflectiveOperationException {
        if(!owner.getServer().isPrimaryThread())throw new IllegalStateException("军需接口必须在Paper主线程调用");
        Plugin core=owner.getServer().getPluginManager().getPlugin("StarCore");if(core==null||!core.isEnabled())throw new IllegalStateException("StarCore未启用");
        ClassLoader loader=core.getClass().getClassLoader();Class<?> apiType=Class.forName(BASE+"api.StarCoreApi",true,loader),contract=Class.forName(BASE+service,true,loader),id=Class.forName(BASE+"module.nation.model.NationId",true,loader);
        Object api=owner.getServer().getServicesManager().load(apiType);if(api==null)throw new IllegalStateException("StarCore API未注册");
        Object found=optional(apiType.getMethod("service",Class.class).invoke(api,contract)).orElseThrow(()->new IllegalStateException(service+"未注册"));return new Access(loader,found,contract,id);
    }
    private record Access(ClassLoader loader,Object service,Class<?> contract,Class<?> idType) {
        Class<?> type(String name)throws ClassNotFoundException {return Class.forName(BASE+name,true,loader);}
        Object call(String name,Class<?>[] signature,Object... args)throws ReflectiveOperationException {return contract.getMethod(name,signature).invoke(service,args);}
        Object id(UUID id)throws ReflectiveOperationException {return idType.getMethod("of",UUID.class).invoke(null,id);}
        UUID uuid(Object value)throws ReflectiveOperationException {return (UUID)idType.getMethod("value").invoke(value);}
        UUID uuidNullable(Object value)throws ReflectiveOperationException {return value==null?null:uuid(value);}
        @SuppressWarnings({"unchecked","rawtypes"}) Object kind(Kind kind)throws ClassNotFoundException {return Enum.valueOf((Class)type(CONTRACT+"$Kind"),kind.name());}
    }
    private static Object get(Class<?> type,Object target,String name)throws ReflectiveOperationException {return type.getMethod(name).invoke(target);}
    private static Optional<?> optional(Object value) {if(!(value instanceof Optional<?> result))throw new IllegalStateException("Expected public Optional");return result;}
    private static IllegalArgumentException unavailable(Throwable failure) {while(failure.getCause()!=null)failure=failure.getCause();return new IllegalArgumentException("核心军需暂不可确认："+failure.getMessage(),failure);}
}
