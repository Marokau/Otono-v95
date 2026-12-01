package kinoko.script.custom;

import kinoko.provider.*;
import kinoko.provider.mob.MobTemplate;
import kinoko.provider.reward.Reward;
import kinoko.provider.wz.WzPackage;
import kinoko.provider.wz.serialize.WzCanvas;
import kinoko.provider.wz.serialize.WzProperty;
import kinoko.script.common.*;
import kinoko.world.field.Field;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Read-only catalogue of installed templates and this server's configured rewards. */
public final class MonsterBook extends ScriptHandler {
    private static final int PAGE_SIZE=8;
    private static final int PREVIOUS=-1,NEXT=-2,BACK=-3;
    private static final Map<Integer,String> sprites=new ConcurrentHashMap<>();

    @Script("otono_monsterbook")
    public static void open(ScriptManager sm) {
        while(true) {
            var menu=new LinkedHashMap<Integer,String>();
            menu.put(0,"Monsters in this map");
            menu.put(1,"Search by name or monster ID");
            int choice=sm.askMenu("#k#eOtono Monster Book#n\r\nIdentify monsters and inspect this server's data.\r\n",menu);
            if(choice==0) browse(sm,currentMap(sm.getField()),true);
            else if(choice==1) {
                String query=sm.askText("#kEnter a monster name or its exact numeric ID.","",1,60).strip();
                browse(sm,search(query),false);
            }
        }
    }

    static List<Integer> currentMap(Field field) {
        var ids=new TreeSet<Integer>();
        field.getMobPool().forEach(m->{if(m.getHp()>0)ids.add(m.getTemplateId());});
        return List.copyOf(ids);
    }

    static List<Integer> search(String query) {
        String q=query.strip();
        if(q.isEmpty())return List.of();
        if(q.matches("[0-9]+")) {
            try {int id=Integer.parseInt(q);return MobProvider.getMobTemplate(id).isPresent()?List.of(id):List.of();}
            catch(NumberFormatException e){return List.of();}
        }
        String needle=q.toLowerCase(Locale.ROOT);
        return StringProvider.getMobNames().entrySet().stream()
                .filter(e->e.getValue().toLowerCase(Locale.ROOT).contains(needle)&&MobProvider.getMobTemplate(e.getKey()).isPresent())
                .map(Map.Entry::getKey).sorted(Comparator.comparing(MonsterBook::name).thenComparingInt(Integer::intValue)).toList();
    }

    static String name(int id) {
        String value=StringProvider.getMobName(id);
        return value==null?"Unnamed monster":value;
    }

    private static void browse(ScriptManager sm,List<Integer> ids,boolean local) {
        int page=0;
        while(true) {
            var menu=new LinkedHashMap<Integer,String>();
            int start=page*PAGE_SIZE,end=Math.min(start+PAGE_SIZE,ids.size());
            for(int n=start;n<end;n++) {
                int id=ids.get(n);var mob=MobProvider.getMobTemplate(id).orElseThrow();
                menu.put(id,name(id)+"  [ID "+id+", Lv. "+mob.getLevel()+"]");
            }
            if(page>0)menu.put(PREVIOUS,"\r\nPrevious page");
            if(end<ids.size())menu.put(NEXT,"Next page");
            menu.put(BACK,"\r\nMain Menu");
            String header="#k#e"+(local?"Monsters in this map":"Search results")+"#n\r\n";
            header+=ids.isEmpty()?(local?"No living monsters are currently present.":"No matching installed monsters found."):
                    ids.size()+" monster types. Page "+(page+1)+" / "+Math.max(1,(ids.size()+PAGE_SIZE-1)/PAGE_SIZE)+".";
            int choice=sm.askMenu(header+"\r\n",menu);
            if(choice==BACK)return;
            if(choice==PREVIOUS&&page>0){page--;continue;}
            if(choice==NEXT&&end<ids.size()){page++;continue;}
            if(ids.contains(choice))detail(sm,choice);
        }
    }

    static String details(int id) {
        MobTemplate m=MobProvider.getMobTemplate(id).orElseThrow();
        String sprite=spritePath(id);
        return "#k#e"+name(id)+"#n\r\n"+(sprite.isEmpty()?"":"#f"+sprite+"#\r\n")+
                "#bMonster ID: "+id+"#k\r\nLevel: "+m.getLevel()+(m.isBoss()?"  (Boss)":"")+
                "\r\nHP: "+m.getMaxHp()+"   MP: "+m.getMaxMp()+
                "\r\nBase EXP: "+m.getExp()+"   At current rate: "+kinoko.server.ServerConfig.applyExpRate(m.getExp())+
                "\r\nWeapon attack: "+m.getPad()+"   Magic attack: "+m.getMad()+
                "\r\nAccuracy: "+m.getAcc()+"   Avoidability: "+m.getEva()+"\r\n\r\n";
    }

    private static void detail(ScriptManager sm,int id) {
        while(true) {
            var menu=new LinkedHashMap<Integer,String>();
            menu.put(0,"Server-configured drops");menu.put(BACK,"\r\nBack to monster list");
            int choice=sm.askMenu(details(id),menu);
            if(choice==BACK)return;
            if(choice==0)drops(sm,id);
        }
    }

    private static void drops(ScriptManager sm,int id) {
        sm.askMenu(dropPage(id),Map.of(BACK,"\r\nBack to monster details"));
    }

    static String dropPage(int id) {
        var rewards=RewardProvider.getMobRewards(id);
        var text=new StringBuilder("#k#e").append(name(id)).append(" - Server-configured drops#n\r\n");
        text.append("These are this server's tables, not a verified official drop list.\r\n");
        if(rewards.isEmpty())text.append("No drops are configured for this monster.\r\n");
        for(Reward reward:rewards)text.append("\r\n").append(dropLine(reward)).append("\r\n");
        return text.toString();
    }

    static String dropLine(Reward r) {
        String item=r.isMoney()?"Mesos":Optional.ofNullable(StringProvider.getItemName(r.getItemId())).orElse("Unknown item");
        String icon=r.isMoney()?"#fItem/Special/0900.img/09000000/iconRaw/0# ":
                ItemProvider.getItemInfo(r.getItemId()).isPresent()?"#i"+r.getItemId()+"# ":"";
        String line=icon+item+(r.isMoney()?"":" [ID "+r.getItemId()+"]")+" x"+r.getMin()+(r.getMax()==r.getMin()?"":"-"+r.getMax())+
                " | Base chance: "+String.format(Locale.ROOT,"%.4f%%",r.getProb()*100);
        if(r.isQuest()) {
            String quest=QuestProvider.getQuestInfo(r.getQuestId()).map(q->q.getQuestName()).orElse("Unknown quest");
            line+="\r\n  Requires active quest "+r.getQuestId()+": "+quest;
        }
        if(r.isFieldRequirement())line+="\r\n  Restricted to map "+r.getFieldId();
        return line;
    }

    static String spritePath(int id) {
        return sprites.computeIfAbsent(id,MonsterBook::findSprite);
    }

    private static String findSprite(int id) {
        try(var wz=WzPackage.from(MobProvider.MOB_WZ)) {
            var visited=new HashSet<Integer>();
            while(visited.add(id)&&visited.size()<=16) {
                String image=String.format(Locale.ROOT,"%07d.img",id);
                Object root=wz.getDirectory().getItem(image);
                if(!(root instanceof kinoko.provider.wz.WzImage entry))return "";
                var prop=entry.getProperty();
                for(String pose:List.of("stand","move","fly")) {
                    if(prop.get(pose) instanceof WzProperty frames && frames.get("0") instanceof WzCanvas)
                        return "Mob/"+image+"/"+pose+"/0";
                }
                if(!(prop.get("info") instanceof WzProperty info)||info.get("link")==null)return "";
                id=WzProvider.getInteger(info.get("link"));
            }
        } catch(IOException|RuntimeException e) {
            // An unavailable preview must not make identification or drop inspection unusable.
            return "";
        }
        return "";
    }
}
