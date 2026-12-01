package com.globaltv.app;
import java.text.Normalizer;
import java.util.Locale;

/** Lightweight offline interpreter for MTv voice and text search. */
public final class AssistantIntentRouter {
    public static final int SEARCH=1, NAVIGATE=2, HELP=3, DIAGNOSTIC=4, INFO=5;
    public static final class Result {
        public final int type; public final String value;
        Result(int type,String value){this.type=type;this.value=value==null?"":value;}
    }
    private AssistantIntentRouter(){}
    public static String normalize(String input){
        if(input==null)return "";
        String value=Normalizer.normalize(input,Normalizer.Form.NFD).replaceAll("\\p{M}+","");
        return value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]"," ").replaceAll("\\s+"," ").trim();
    }
    public static Result interpret(String input){
        String q=normalize(input);
        if(q.isEmpty()||q.matches(".*\\b(aide|comment faire|que peux tu faire|commandes)\\b.*"))return new Result(HELP,"");
        if(q.matches(".*\\b(diagnostic|diagnostique|etat de l application|probleme|panne)\\b.*"))return new Result(DIAGNOSTIC,"");
        if(q.matches(".*\\b(actualise|actualiser|rafraichis|rafraichir|recharge les sources)\\b.*"))
            return new Result(INFO,"Pour éviter une actualisation accidentelle, ouvre Sources & paramètres et lance l'actualisation depuis cette rubrique.");
        String target=q;
        String[] prefixes={"s il te plait ","stp ","ouvre ","affiche ","va dans ","va sur ","montre moi ","montre ","accede a "};
        for(String prefix:prefixes)if(target.startsWith(prefix)){target=target.substring(prefix.length()).trim();break;}
        String[] articles={"les ","le ","la ","l ","mes "};
        for(String article:articles)if(target.startsWith(article)){target=target.substring(article.length()).trim();break;}
        String[][] sections={
            {"TV EN DIRECT","tv en direct","television","chaines","chaine","live tv"},
            {"FILMS","films","film"},{"SÉRIES","series","serie"},{"ANIMÉS","animes","anime","dessins animes"},
            {"SPORTS","sports","sport"},{"FAVORIS","favoris","mes favoris"},{"HISTORIQUE","historique","recemment regardes","vus recemment"},
            {"GUIDE TV","guide tv","programmes","programme tv","epg"},{"ACCUEIL","accueil","maison"},
            {"DOCUMENTAIRE","documentaires","documentaire"},{"NOVELAS","novelas"},{"JEUNESSE","jeunesse","enfants"},
            {"DIVERTISSEMENT","divertissement"},{"MAGAZINE","magazine","magazines"},{"ÉDUCATION","education"},
            {"SCIENCE & TECHNOLOGIE","science","technologie","sciences"}
        };
        for(String[] section:sections)for(int i=1;i<section.length;i++)
            if(target.equals(section[i])||target.startsWith(section[i]+" "))return new Result(NAVIGATE,section[0]);
        String[] searchPrefixes={"recherche ","rechercher ","cherche ","trouve ","trouver ","quel est ","quelles sont ","je veux voir ","lance "};
        for(String prefix:searchPrefixes)if(target.startsWith(prefix)){target=target.substring(prefix.length()).trim();break;}
        return target.isEmpty()?new Result(HELP,""):new Result(SEARCH,target);
    }
    public static String helpText(){
        return "ASSISTANT MTv (hors ligne)\n\n• « Cherche France 24 » : recherche une chaîne ou un contenu\n• « Ouvre les favoris » : ouvre une rubrique\n• « Affiche le guide TV » : ouvre le programme\n• « Diagnostic » : affiche le dernier rapport AutoPilot\n\nLa reconnaissance vocale dépend du service vocal Android installé sur l'appareil.";
    }
}