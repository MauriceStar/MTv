package com.globaltv.app;

import java.text.Normalizer;
import java.util.Locale;

/**
 * Interpreteur vocal local et leger.
 * Ne declenche jamais une lecture automatiquement : une recherche affiche les resultats,
 * et l'utilisateur choisit lui-meme le contenu a lancer.
 */
public final class AssistantIntentRouter {
    public static final int SEARCH=1, NAVIGATE=2, HELP=3, DIAGNOSTIC=4, INFO=5;

    public static final class Result {
        public final int type;
        public final String value;
        Result(int type,String value){this.type=type;this.value=value==null?"":value;}
    }

    private AssistantIntentRouter(){}

    public static String normalize(String input){
        if(input==null)return "";
        String value=Normalizer.normalize(input,Normalizer.Form.NFD).replaceAll("\\p{M}+","");
        return value.toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9 ]"," ")
            .replaceAll("\\s+"," ").trim();
    }

    public static Result interpret(String input){
        String q=normalize(input);
        if(q.isEmpty()||containsAny(q,"aide","comment faire","que peux tu faire","que sais tu faire","commandes","aide moi"))
            return new Result(HELP,"");

        if(containsAny(q,"diagnostic","diagnostique","etat de l application","etat de autopilot","etat autopilot","probleme","panne","sante de l application"))
            return new Result(DIAGNOSTIC,"");

        if(containsAny(q,"actualise","actualiser","rafraichis","rafraichir","recharge les sources","mets a jour les sources"))
            return new Result(INFO,"Pour éviter une actualisation accidentelle, ouvre Sources & paramètres et lance l'actualisation depuis cette rubrique.");

        String target=stripPolitePrefix(q);
        target=stripLeadingArticle(target);

        String[][] sections={
            {"TV EN DIRECT","tv en direct","television","chaines","chaine","live tv","tele en direct"},
            {"RADIO","radio","radios","stations radio","radio en direct"},
            {"SPORTS","sports","sport"},
            {"MUSIQUE","musique","musiques","clips","videos musicales"},
            {"FILMS","films","film","long metrage","longs metrages"},
            {"CINÉMA","cinema","cine","cinemas"},
            {"SÉRIES","series","serie","feuilletons"},
            {"DIVERTISSEMENT","divertissement","divertissements","varietes"},
            {"INFOS","actualites","actualite","infos","information","informations","journal"},
            {"DOCUMENTAIRE","documentaires","documentaire","docs"},
            {"MAGAZINE","magazine","magazines"},
            {"JEUNESSE","jeunesse","enfants","dessins pour enfants"},
            {"NOVELAS","novelas","telenovelas"},
            {"ANIMÉS","animes","anime","dessins animes","mangas"},
            {"ÉDUCATION","education","educatif","educatifs","apprentissage"},
            {"SCIENCE & TECHNOLOGIE","science","technologie","sciences","technologies"},
            {"RELIGION","religion","religions","spirituel"},
            {"FAVORIS","favoris","mes favoris","ma liste"},
            {"HISTORIQUE","historique","recemment regardes","vus recemment","derniers contenus"},
            {"GUIDE TV","guide tv","programmes","programme tv","epg","grille tv"},
            {"ACCUEIL","accueil","maison","page d accueil"}
        };
        for(String[] section:sections){
            for(int i=1;i<section.length;i++){
                if(target.equals(section[i])||target.startsWith(section[i]+" "))
                    return new Result(NAVIGATE,section[0]);
            }
        }

        String[] searchPrefixes={
            "recherche ","rechercher ","cherche ","cherches ","trouve ","trouver ",
            "je cherche ","je recherche ","je voudrais voir ","je veux voir ",
            "montre moi ","fais voir ","mets ","met ","joue ","lance ",
            "recherche moi ","peux tu trouver "
        };
        for(String prefix:searchPrefixes){
            if(target.startsWith(prefix)){
                target=target.substring(prefix.length()).trim();
                break;
            }
        }
        target=stripLeadingArticle(target);
        return target.isEmpty()?new Result(HELP,""):new Result(SEARCH,target);
    }

    private static String stripPolitePrefix(String value){
        String[] prefixes={"s il te plait ","s il vous plait ","stp ","svp ","ouvre ","ouvrir ",
            "affiche ","va dans ","va sur ","rends toi dans ","rends toi sur ",
            "montre moi ","montre ","accede a ","accède à "};
        for(String prefix:prefixes)if(value.startsWith(prefix))return value.substring(prefix.length()).trim();
        return value;
    }

    private static String stripLeadingArticle(String value){
        String[] articles={"les ","le ","la ","l ","mes ","mon ","ma ","des ","du "};
        for(String article:articles)if(value.startsWith(article))return value.substring(article.length()).trim();
        return value;
    }

    private static boolean containsAny(String value,String... terms){
        for(String term:terms)if(value.equals(term)||value.contains(term))return true;
        return false;
    }

    public static String helpText(){
        return "ASSISTANT MTv (hors ligne)\n\n"
            +"• « Cherche France 24 » : recherche une chaîne ou un contenu\n"
            +"• « Mets France 24 » : recherche France 24 sans lancer la lecture automatiquement\n"
            +"• « Ouvre la radio » : ouvre la rubrique Radio\n"
            +"• « Va dans les films » : ouvre les films\n"
            +"• « Affiche mes favoris » : ouvre les favoris\n"
            +"• « Montre le Guide TV » : ouvre le programme\n"
            +"• « Diagnostic » : affiche le rapport AutoPilot\n\n"
            +"L'assistant fonctionne localement. La reconnaissance vocale dépend du service vocal Android installé sur l'appareil.";
    }
}