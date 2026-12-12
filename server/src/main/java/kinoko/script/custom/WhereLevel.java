package kinoko.script.custom;

import kinoko.script.common.Script;
import kinoko.script.common.ScriptHandler;
import kinoko.script.common.ScriptManager;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.script.party.DojoPQ;
import kinoko.script.party.EllinForestPQ;
import kinoko.script.party.HenesysPQ;
import kinoko.script.party.HerbTownPQ;
import kinoko.script.party.KerningPQ;
import kinoko.script.party.LudibriumMazePQ;
import kinoko.script.party.LudibriumPQ;
import kinoko.script.party.MagatiaPQ;
import kinoko.script.party.OrbisPQ;
import java.util.Map;

/** Small v95 activity guide. Only implemented destinations are listed. */
public final class WhereLevel extends ScriptHandler {
    @Script("otono_wherelevel")
    public static void guide(ScriptManager sm) {
        if (sm.getUser().isAutomated()) return;
        while (true) {
            int main = sm.askMenu("#eOtono WhereLevel#n\r\nChoose an activity guide.\r\n", Map.of(0,"Party Quests",2,"Interim Job Advancement"));
            if (main == 2) {
                JobAdvancement.guide(sm);
                continue;
            }
            if (main != 0) return;
            while (true) {
                var quests = new java.util.TreeMap<>(Map.ofEntries(
                        Map.entry(0,"Henesys PQ: Level 10 or above, 3-6 players"),
                        Map.entry(1,"Kerning City PQ: Levels 20-200, 3-4 players"),
                        Map.entry(2,"Ludibrium PQ: Levels 30-200, 3-6 players"),
                        Map.entry(3,"Ellin Forest PQ: Levels 44-55, 4-6 Adventurers"),
                        Map.entry(4,"Orbis PQ: Levels 50-200, 3-6 players"),
                        Map.entry(5,"Herb Town / Lord Pirate PQ: Levels 55-100, 3-6 players"),
                        Map.entry(6,"Ludibrium Maze PQ: Levels 51-70, 3-6 players"),
                        Map.entry(7,"Magatia / Romeo and Juliet PQ: Levels 71-85, 4 players"),
                        Map.entry(8,"Zakum battle: Level 50 or above"),
                        Map.entry(10,"\r\nMain Menu")));
                if (DojoPQ.previewEnabled()) quests.put(9,"Mu Lung Dojo route preview: Level 25 or above");
                int activity = sm.askMenu("#eParty Quests#n\r\nChoose an activity for its summary and entrance teleport.\r\n", quests);
                if (activity == 10) break;
                if (activity == 9) {
                    if (DojoPQ.previewEnabled() && dojoGuide(sm)) return;
                    continue;
                }
                if (activity == 7) {
                    if (magatiaGuide(sm)) return;
                    continue;
                }
                boolean ludi=activity==2;boolean orbis=activity==4;boolean zakum=activity==8;boolean henesys=activity==0;boolean ellin=activity==3;boolean herb=activity==5;boolean lmpq=activity==6;
                int choice = sm.askMenu(lmpq?
                        "#eLudibrium Maze Party Quest#n\r\n#bLevels:#k 51-70\r\n#bParty size:#k 3-6\r\n#bTime limit:#k 15 minutes\r\n\r\n" +
                        "Speak to Rolly atop the clock tower to enter or assemble a crew. Hunt the monsters from the maze boxes and have the leader bring at least 30 tickets to Pietri in Room 16. This is separate from the regular Ludibrium PQ.\r\n\r\n":herb?
                        "#eHerb Town / Lord Pirate PQ#n\r\n#bLevels:#k 55-100\r\n#bParty size:#k 3-6\r\n\r\n" +
                        "Speak to Guon to register or assemble five companions. Turn in 20 marks from each of the three waves, clear the decks, seal four doors with Old Metal Keys, and defeat Lord Pirate. The optional rooms and alternate boss routes are not available in this build.\r\n\r\n":ellin?
                        "#eEllin Forest / Forest of Poison Haze PQ#n\r\n#bLevels:#k 44-55 (Adventurers only)\r\n#bParty size:#k 4-6\r\n#bTime limit:#k 30 minutes\r\n\r\n" +
                        "Speak to Ellin to register your party or assemble three companions. Clear the Poisoned Lord Trees, dilute poison, find your way through the maze, capture 20 Sprights, and use the Purple Stone to summon the Poison Golem. Hero disguises are not yet available.\r\n\r\n":henesys?"#eHenesys / Moon Bunny\'s Rice Cake PQ#n\r\n#bLevels:#k 10+ (recommended 10-20)\r\n#bParty size:#k 3-6\r\n#bTime limit:#k 10 minutes\r\n\r\nSpeak to Tory in the Moon Bunny Lobby to enter or assemble a crew. Plant the six Primrose Seeds, protect the Moon Bunny, and bring 10 rice cakes to Growlie.\r\n\r\n":zakum?"#eZakum Battle#n\r\nBring an Eye of Fire and speak to Adobis. A dedicated level-150 crew is available there. Defeat eight arms and three body phases. The separate trials are unfinished.\r\n\r\n":orbis?"#eOrbis / Remnants of the Goddess PQ#n\r\n#bLevels:#k 50-200\r\n#bParty size:#k 3-6\r\n#bTime limit:#k 60 minutes\r\n\r\nRestore Minerva\'s statue, defeat Papa Pixie and grow the Grass of Life. Speak to Wonky the Fairy to register your party or assemble the level-50 crew. The crew handles room objectives and garden combat. You lead room travel and start the garden.\r\n\r\n":ludi?"#eLudibrium / Dimensional Crack PQ#n\r\n#bLevels:#k 30-200\r\n#bParty size:#k 3-6\r\n#bTime limit:#k 60 minutes\r\n\r\nDefeat the Ratz, collect ten passes from boxes, clear the dark rooms, follow the fixed box route, solve the equation and defeat Alishar. Assemble your party and speak to the Red Sign at Eos Tower 101st Floor.\r\n\r\n":"#eKerning City Party Quest#n\r\n#bLevels:#k 20-200\r\n#bParty size:#k 3-4\r\n#bTime limit:#k 30 minutes\r\n\r\n" +
                        "Work together on Cloto's coupon missions, rope and platform puzzles, then defeat King Slime. " +
                        "Speak with Lakelis in the lobby to enter. Normal entry requirements apply.\r\n\r\n",
                        Map.of(0,lmpq?"Teleport to Rolly on the clock tower":herb?"Teleport to Guon at the pirate ship":ellin?"Teleport to the Ellin Forest PQ entrance":henesys?"Teleport to the Moon Bunny Lobby":zakum?"Teleport to Zakum registration":orbis?"Teleport to the OPQ entrance":ludi?"Teleport to the LPQ entrance":"Teleport to the KPQ lobby",1,"Back"));
                if (choice != 0) continue;
                if (sm.getField().getFieldStorage() instanceof InstanceFieldStorage) {
                    sm.sayOk("Please leave your current activity normally before traveling to another entrance.");
                    return;
                }
                if (sm.getUser().getHp() <= 0) {
                    sm.sayOk("Please revive before traveling.");
                    return;
                }
                if(lmpq) {
                    sm.warp(LudibriumMazePQ.LOBBY,LudibriumMazePQ.LOBBY_PORTAL);
                    return;
                }
                sm.warp(herb?HerbTownPQ.LOBBY:ellin?EllinForestPQ.LOBBY:henesys?HenesysPQ.LOBBY:zakum?kinoko.script.party.ZakumBattle.LOBBY:orbis?OrbisPQ.LOBBY:ludi?LudibriumPQ.LOBBY:KerningPQ.LOBBY);
                return;
            }
        }
    }

    private static boolean magatiaGuide(ScriptManager sm) {
        int destination = sm.askMenu("#eMagatia / Romeo and Juliet PQ#n\r\n#bLevels:#k 71-85\r\n" +
                "#bParty size:#k Exactly four living players\r\n#bTime limit:#k 45 minutes\r\n\r\n" +
                "Bring a thief with Haste (or 120% Jump) and a magician with maxed Teleport. " +
                "The leader registers at either society. You can assemble a Crusader, Hermit and Priest in either lobby.\r\n",
                Map.of(0,"Romeo: Zenumist Society",1,"Juliet: Alcadno Society",2,"Back"));
        if (destination != 0 && destination != 1) return false;
        if (sm.getField().getFieldStorage() instanceof InstanceFieldStorage) {
            sm.sayOk("Please leave your current activity normally before traveling to another entrance.");
            return true;
        }
        if (sm.getUser().getHp() <= 0) {
            sm.sayOk("Please revive before traveling.");
            return true;
        }
        sm.warp(destination == 0 ? MagatiaPQ.ROMEO_LOBBY : MagatiaPQ.JULIET_LOBBY, "sp");
        return true;
    }

    private static boolean dojoGuide(ScriptManager sm) {
        int destination=sm.askMenu("#eMu Lung Dojo (route preview)#n\r\n#bLevel:#k 25+ by yourself or a party of 3-6 "
                +"within 30 levels of each other.\r\n\r\nTalk to So Gong to start. The native boss floors and rest stops work in this draft, "
                +"but special gauge powers, historical points and belts are not available.\r\n",
                Map.of(0,"Teleport to So Gong in the Dojo Hall",1,"Back"));
        if(destination!=0)return false;
        if (sm.getField().getFieldStorage() instanceof InstanceFieldStorage) {
            sm.sayOk("Please leave your current activity normally before traveling to another entrance.");
            return true;
        }
        if (sm.getUser().getHp() <= 0) {
            sm.sayOk("Please revive before traveling.");
            return true;
        }
        sm.warp(925020001,"sp");
        return true;
    }
}
