package dev.starworld.military;

import dev.starworld.domain.WorldState.Site;
import dev.starworld.integration.MilitarySupplyPort.*;
import dev.starworld.military.MilitaryState.Terms;
import java.io.*;
import java.util.*;

/** Immutable plan terms survive configuration changes. Canonical decoding rejects hidden fields. */
public final class MilitaryCodec {
    private MilitaryCodec() {}
    public static String encode(Terms t) {
        try {var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);out.writeInt(1);
            for(UUID id:List.of(t.actor(),t.nation(),t.source(),t.depot(),t.route()))uuid(out,id);
            out.writeUTF(t.fingerprint());out.writeUTF(t.kind().name());uuid(out,t.target());out.writeLong(t.targetCreated());site(out,t.destination());
            for(UUID id:List.of(t.line(),t.war(),t.battlefield()))uuid(out,id);site(out,t.start());site(out,t.end());
            out.writeBoolean(t.wall()!=null);if(t.wall()!=null)uuid(out,t.wall());out.writeInt(t.units());out.writeInt(t.interval());out.writeInt(t.maximumBatches());
            out.writeInt(t.costs().size());for(String key:new TreeSet<>(t.costs().keySet())){out.writeUTF(key);out.writeLong(t.costs().get(key));}
            out.flush();return Base64.getEncoder().encodeToString(bytes.toByteArray());
        } catch(IOException impossible){throw new IllegalStateException(impossible);}
    }
    public static Terms decode(String encoded) {
        if(encoded==null||encoded.length()>16000)throw new IllegalArgumentException("Military terms too large");
        try {var in=new DataInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(encoded)));if(in.readInt()!=1)throw new IllegalArgumentException("Unknown military terms version");
            UUID actor=uuid(in),nation=uuid(in),source=uuid(in),depot=uuid(in),route=uuid(in);String fingerprint=in.readUTF();Kind kind=Kind.valueOf(in.readUTF());UUID target=uuid(in);long created=in.readLong();Site destination=site(in);
            UUID line=uuid(in),war=uuid(in),battlefield=uuid(in);Site start=site(in),end=site(in);UUID wall=in.readBoolean()?uuid(in):null;int units=in.readInt(),interval=in.readInt(),batches=in.readInt(),count=in.readInt();
            if(count<1||count>16)throw new IllegalArgumentException("Invalid military input count");Map<String,Long> costs=new TreeMap<>();for(int i=0;i<count;i++)if(costs.put(in.readUTF(),in.readLong())!=null)throw new IllegalArgumentException("Duplicate military input");
            Terms result=new Terms(actor,nation,source,depot,route,fingerprint,kind,target,created,destination,line,war,battlefield,start,end,wall,units,interval,batches,costs);
            if(in.read()!=-1||!encode(result).equals(encoded))throw new IllegalArgumentException("Noncanonical military terms");return result;
        }catch(IOException invalid){throw new IllegalArgumentException("Corrupt military terms",invalid);}
    }
    private static void uuid(DataOutputStream out,UUID id)throws IOException{out.writeLong(id.getMostSignificantBits());out.writeLong(id.getLeastSignificantBits());}
    private static UUID uuid(DataInputStream in)throws IOException{return new UUID(in.readLong(),in.readLong());}
    private static void site(DataOutputStream out,Site site)throws IOException{uuid(out,site.worldId());out.writeUTF(site.worldName());out.writeInt(site.x());out.writeInt(site.y());out.writeInt(site.z());}
    private static Site site(DataInputStream in)throws IOException{return new Site(uuid(in),in.readUTF(),in.readInt(),in.readInt(),in.readInt());}
}
