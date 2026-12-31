package org.pcs.ambridge;
import java.util.*;
final class Schema {
    static String canon(String s){return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]","");}
    static String column(List<String> all,String... names){
        for(String n:names)for(String c:all)if(canon(c).equals(n))return c;
        return null;
    }
    static String quote(String name){return "\""+name.replace("\"","\"\"")+"\"";}
    static final class Match {
        final String table,ts,artist,title,event;
        final int score;
        Match(String table,List<String> cols){
            this.table=table;
            String n=canon(table);
            ts=column(cols,"playedatms","playedat","playedatutc","playedatsec","playedatseconds","playedatmillis","playedtimestamp","playtimems","scrobbledat","scrobbletime","scrobbletimestamp","timems","timestampms","timestampmillis","timestamp","timeunix","uts","tsms","ts","starttime","listenedat","playtime","time","eventtime","dateplayed");
            artist=column(cols,"artist","artistname","trackartist","artists","artisttext","artistnormalized","normartist","artistnorm","artistkey");
            title=column(cols,"title","track","trackname","tracktitle","songtitle","songname","song","name","titlekey","normtitle","normtrack","tracknorm","titlenorm","trackkey");
            event=column(cols,"event");
            boolean excluded=n.contains("pending")||n.contains("queue")||n.contains("cache")||n.contains("failed")||n.contains("backup")||n.contains("deleted")||n.contains("aggregate")||n.contains("summary")
                ||column(cols,"playcount","totalplays","listencount","scrobblecount")!=null;
            score=ts==null||artist==null||title==null||excluded?0:
                n.matches("(scrobbles?|plays?|playevents?|playhistory|listens?|listeninghistory|panoscrobbles)")?3:
                n.matches(".*(listen|scrobbl|history|plays|event).*")?2:1;
        }
        String select(){
            if(score==0)throw new IllegalStateException();
            return "SELECT "+quote(ts)+","+quote(artist)+","+quote(title)+(event==null?"":","+quote(event))+" FROM "+quote(table)+" LIMIT 500001";
        }
    }
    static Match choose(Map<String,List<String>> tables){
        Match best=null;int score=0;
        for(Map.Entry<String,List<String>> e:tables.entrySet()){
            Match m=new Match(e.getKey(),e.getValue());
            if(m.score>score){score=m.score;best=m;}
            else if(m.score==score)best=null;
        }
        return best;
    }
}
