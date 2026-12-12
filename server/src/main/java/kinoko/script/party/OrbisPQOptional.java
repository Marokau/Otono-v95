package kinoko.script.party;

import kinoko.packet.field.MobPacket;
import kinoko.provider.ItemProvider;
import kinoko.provider.MapProvider;
import kinoko.provider.WzProvider;
import kinoko.provider.wz.WzPackage;
import kinoko.provider.wz.WzImage;
import kinoko.provider.wz.serialize.WzProperty;
import kinoko.provider.wz.serialize.WzCanvas;
import kinoko.util.Rect;
import kinoko.server.field.Instance;
import kinoko.world.field.mob.Mob;
import kinoko.world.field.reactor.Reactor;
import kinoko.world.user.User;
import kinoko.provider.map.PortalInfo;
import java.time.Instant;
import java.util.*;

/** Optional native jail route. Trap shapes and damage come from Map.wz. */
public final class OrbisPQOptional {
    public static final int HUB = 920010900;
    public static final List<Integer> JAILS = List.of(920010910, 920010920, 920010930);
    public static final List<Integer> MAPS = List.of(HUB, 920010910, 920010911, 920010912,
            920010920, 920010921, 920010922, 920010930, 920010931, 920010932);
    // Item membership follows the saved Hidden Street guide. Weights and stack sizes are unconfirmed.
    private static final List<List<Integer>> CRYSTALS = List.of(
            List.of(4004000,4004001,4004002,4004003,4004004,4005000,4005001,4005002,4005003,4005004),
            List.of(4004004,4004002,4004001),
            List.of(4004000,4004001,4004002,4004003,4004004));
    private static final List<List<Integer>> SUPPLIES = List.of(
            List.of(2000006,2000004,2000005,2020015,2020013,1082107,1082099,1082093),
            List.of(2000006,2000005,2020014,2020013,1082098),
            List.of(1082096,1082104));

    private OrbisPQOptional() {}

    static OrbisPQ.Travel resolvePortal(User user, PortalInfo portal) {
        int map=user.getFieldId();
        if(!MAPS.contains(map))return null;
        String name=portal.getPortalName();
        if(map==HUB && name.matches("in0[1-3]")) {
            int jail=JAILS.get(name.charAt(3)-'1');
            return new OrbisPQ.Travel(jail,"out00",false,true,"");
        }
        if(JAILS.contains(map) && name.equals("in00")) {
            if(!user.getField().getMobPool().isEmpty())
                return new OrbisPQ.Travel(0,"",false,false,"Clear the Luinels before entering Jail Storage.");
            return new OrbisPQ.Travel(map+2,"out00",false,true,"");
        }
        if(portal.hasDestinationField() &&
                (MAPS.contains(portal.getDestinationFieldId()) || portal.getDestinationFieldId()==OrbisPQ.CENTER))
            return new OrbisPQ.Travel(portal.getDestinationFieldId(),portal.getDestinationPortalName(),false,true,"");
        return new OrbisPQ.Travel(0,"",false,false,"Use the jail entrance or return portal.");
    }

    static boolean reactorChanged(Instance instance, User user, Reactor reactor) {
        int map=reactor.getField().getFieldId();
        if(!MAPS.contains(map))return false;
        if(JAILS.contains(map) && reactor.getTemplateId()==2008007) {
            int lowest=reactor.getField().getMapInfo().getReactorInfos().stream()
                    .filter(r->r.getTemplateId()==2008007).mapToInt(r->r.getY()).max().orElseThrow();
            if(reactor.getY()>=lowest-100) {
                instance.setVariable("jail_owner_"+map,String.valueOf(user.getCharacterId()));
                instance.setVariable("jail_active_"+map,String.valueOf(reactor.getState()));
                for(Trap trap:Traps.BY_MAP.get(map))reactor.getField().setObjectState(trap.name(),reactor.getState());
            }
        } else if(reactor.isLastState()) {
            String key="optional_box_"+map+"_"+reactor.getId();
            if(OrbisPQ.flag(instance,key))return true;
            instance.setVariable(key,"1");
            int jail=JAILS.stream().filter(id->map==id+1 || map==id+2).findFirst().orElseThrow();
            int index=JAILS.indexOf(jail);
            List<Integer> pool=(reactor.getTemplateId()==2002017?CRYSTALS:SUPPLIES).get(index);
            List<Integer> valid=pool.stream().filter(id->ItemProvider.getItemInfo(id).isPresent()).toList();
            if(!valid.isEmpty())OrbisPQ.drop(reactor,user,valid.get(kinoko.util.Util.getRandom(0,valid.size()-1)),1);
        }
        return true;
    }

    static void update(Instance instance) {
        if(Instant.now().isAfter(instance.getExpireTime()) || OrbisPQ.flag(instance,"failed"))return;
        for(int jail:JAILS) {
            if(!OrbisPQ.flag(instance,"jail_active_"+jail))continue;
            var field=instance.getFieldStorage().getFieldById(jail).orElse(null);
            if(field==null)continue;
            // Credit the original switch operator only while still participating in this instance.
            User owner=OrbisPQ.members(instance).stream().filter(u->u.getCharacterId()==
                    OrbisPQ.number(instance,"jail_owner_"+jail)).findFirst().orElse(null);
            if(owner==null || owner.getField()!=field)continue;
            var mobs=new ArrayList<Mob>();field.getMobPool().forEach(mobs::add);
            for(Mob mob:mobs) {
                if(mob.getTemplateId()!=9300044 || mob.getHp()<=0)continue;
                Rect body=kinoko.bot.CrewEncounters.bounds(mob);
                Trap trap=Traps.BY_MAP.get(jail).stream()
                        .filter(t->overlaps(t.area(),body)).findFirst().orElse(null);
                if(trap==null)continue;
                int damage=Math.min(mob.getHp(),trap.damage());
                field.broadcastPacket(MobPacket.mobDamaged(mob,damage));
                mob.damage(owner,damage,0);
            }
        }
    }
    private static boolean overlaps(Rect first,Rect second){
        return first.getLeft()<=second.getRight() && first.getRight()>=second.getLeft()
                && first.getTop()<=second.getBottom() && first.getBottom()>=second.getTop();
    }

    record Trap(String name,Rect area,int damage) {}
    static List<Trap> traps(int map){return Traps.BY_MAP.getOrDefault(map,List.of());}

    private static final class Traps {
        static final Map<Integer,List<Trap>> BY_MAP=load();
        private static Map<Integer,List<Trap>> load(){
            Map<Integer,List<Trap>> result=new HashMap<>();
            try(var archive=WzPackage.from(MapProvider.MAP_WZ)){
                var artwork=(WzImage)archive.getItem("Obj/trap.img");
                for(int map:JAILS){
                    var image=(WzImage)archive.getItem("Map/Map9/"+map+".img");
                    List<Trap> traps=new ArrayList<>();
                    for(int layer=0;layer<8;layer++){
                        if(!(image.getProperty().get(String.valueOf(layer)) instanceof WzProperty properties)
                                || !(properties.get("obj") instanceof WzProperty objects))continue;
                        for(Object value:objects.getItems().values()){
                            var object=(WzProperty)value;
                            String name=object.get("name");
                            if(name==null || !name.startsWith("trap"))continue;
                            var active=(WzProperty)artwork.getProperty().getItem("mobHunt/spear/"+object.get("l2")+"/s1");
                            Rect area=null;
                            for(Object frame:active.getItems().values()){
                                if(!(frame instanceof WzCanvas canvas))continue;
                                var data=canvas.getProperty();
                                if(data.get("lt")==null || data.get("rb")==null)continue;
                                Rect bounds=WzProvider.getRect(data);
                                area=area==null?bounds:area.union(bounds);
                            }
                            if(area==null)throw new IllegalStateException("Missing native jail trap bounds");
                            if(WzProvider.getInteger(object.get("f"),0)!=0)area=area.flipX();
                            area=area.translate(WzProvider.getInteger(object.get("x")),WzProvider.getInteger(object.get("y")));
                            traps.add(new Trap(name,area,WzProvider.getInteger(active.get("mobdamage"))));
                        }
                    }
                    if(traps.isEmpty())throw new IllegalStateException("Missing native jail traps");
                    result.put(map,List.copyOf(traps));
                }
            }catch(java.io.IOException error){throw new IllegalStateException("Unable to load OPQ jail traps",error);}
            return Map.copyOf(result);
        }
    }

}
