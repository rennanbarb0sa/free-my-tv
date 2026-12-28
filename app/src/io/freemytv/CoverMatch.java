package io.freemytv;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * RClean: which libretro-thumbnails box art belongs to a game's file name, and which games are for two players. Plain
 * Java, no Android, so tools/test-games.sh checks it on a computer.
 */
final class CoverMatch {
    private CoverMatch() {}

    /**
     * Games for two players (or more) at once or taking turns, by title (as key() writes it, the part before " - "):
     * the badge on their cards.
     */
    private static final Set<String> TWO_PLAYERS = new HashSet<>(Arrays.asList(
        // Super Nintendo
        "contra iii", "donkey kong country", "donkey kong country 2", "donkey kong country 3", "goof troop",
        "super mario all stars super mario world", "super mario all stars", "super mario world", "super mario kart",
        "street fighter ii", "street fighter ii turbo", "super street fighter ii", "mortal kombat", "mortal kombat ii",
        "mortal kombat 3", "ultimate mortal kombat 3", "killer instinct", "nba jam", "nba jam tournament edition",
        "teenage mutant ninja turtles iv", "final fight 2", "final fight 3", "secret of mana", "super bomberman",
        "super bomberman 2", "super bomberman 3", "super bomberman 4", "super bomberman 5", "international superstar soccer",
        "international superstar soccer deluxe", "top gear", "top gear 2", "top gear 3000", "sunset riders",
        "zombies ate my neighbors", "kirby super star", "lost vikings", "battletoads double dragon", "knights of the round",
        "king of dragons", "pocky rocky", "pocky rocky 2", "super double dragon", "rock n roll racing", "uniracers",
        "tetris attack", "great circus mystery starring mickey minnie", "disneys magical quest 3 starring mickey donald",
        "legend of the mystical ninja", "tiny toon adventures buster busts loose", "biker mice from mars",
        "fifa soccer 96", "fifa 97", "fifa 98 road to world cup", "super tennis", "nhl 94", "power rangers",
        // Nintendo 64
        "mario kart 64", "super smash bros", "goldeneye 007", "perfect dark", "mario party", "mario party 2",
        "mario party 3", "diddy kong racing", "star fox 64", "wave race 64", "1080 snowboarding", "f zero x",
        "bomberman 64", "pokemon stadium", "pokemon stadium 2", "mario tennis", "mario golf", "wcw nwo revenge",
        "wwf no mercy", "banjo tooie", "conkers bad fur day", "mortal kombat trilogy", "mortal kombat 4",
        "international superstar soccer 64", "international superstar soccer 98", "nba jam 99", "rush 2",
        "san francisco rush", "cruisn usa", "cruisn world", "star wars episode i racer", "beetle adventure racing",
        "tony hawks pro skater", "tony hawks pro skater 2", "excitebike 64", "snowboard kids", "snowboard kids 2",
        "turok 2", "quake ii", "rakuga kids", "smash bros", "super bomber man", "super bomber man 2",
        "super bomber man 3", "super bomber man 4", "super bomber man 5"));
    private static final Map<String, Boolean> twoPlayersOf = new HashMap<>();

    static boolean twoPlayers(String name) {
        Boolean known = twoPlayersOf.get(name);
        if (known == null) twoPlayersOf.put(name, known = isTwoPlayers(name));
        return known;
    }

    private static boolean isTwoPlayers(String name) {
        int dash = name.indexOf(" - ");
        String main = key(dash > 0 ? name.substring(0, dash) : name);
        return TWO_PLAYERS.contains(main) || TWO_PLAYERS.contains(main.replaceFirst("^the ", ""))
                || TWO_PLAYERS.contains(key(name));
    }

    /**
     * The box art for a file name: the exact name, its No-Intro form ((U) [!] → (USA)), then the closest title. A
     * close title has every word of the file's (in any order), or the file is its initials ("DKC2"); the region the
     * file names wins, then USA. Null when nothing is close (hacks and translations).
     */
    static String bestCover(String base, List<String> names) {
        Set<String> all = new HashSet<>(names);
        for (String n : coverNames(base)) if (all.contains(n)) return n;
        String region = regionOf(base);
        List<String> want = words(key(base));
        if (want.isEmpty()) return null;
        String fileKey = String.join("", want);
        String best = null;
        double bestScore = 0;
        int bestRank = Integer.MAX_VALUE;
        for (String n : names) {
            String title = key(n);
            List<String> has = words(title);
            int dash = n.indexOf(" - ");
            List<String> main = words(key(dash > 0 ? n.substring(0, dash) : n));
            double score;
            if (title.replace(" ", "").equals(fileKey)) {
                score = 1;
            } else if (has.containsAll(want)) {
                Set<String> union = new HashSet<>(has);
                union.addAll(want);
                score = 0.9 * want.size() / union.size();
                if (score < 0.4) continue;
            } else if (fileKey.length() >= 2 && fileKey.equals(initials(main))) {
                score = 0.8;
            } else {
                continue;
            }
            int rank = regionRank(n, region) * 100 + n.length() / 4;
            if (score > bestScore + 1e-9 || Math.abs(score - bestScore) < 1e-9 && rank < bestRank) {
                best = n;
                bestScore = score;
                bestRank = rank;
            }
        }
        return best;
    }

    /** The title alone, for comparing: lower case, no (…) or […], "&" as "and", only letters and digits. */
    static String key(String s) {
        String t = s.toLowerCase(Locale.ROOT).replaceAll("\\([^)]*\\)|\\[[^]]*\\]", " ").replace("&", " and ")
                .replace("'", "");
        t = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return t.replaceAll("[^a-z0-9]+", " ").trim();
    }

    private static List<String> words(String key) {
        List<String> out = new ArrayList<>();
        for (String w : key.split(" ")) if (!w.isEmpty()) out.add(w);
        return out;
    }

    /** "donkey kong country 2" → "dkc2". */
    private static String initials(List<String> words) {
        StringBuilder b = new StringBuilder();
        for (String w : words) {
            if (w.equals("the") || w.equals("of") || w.equals("and")) continue;
            b.append(Character.isDigit(w.charAt(0)) ? w : w.substring(0, 1));
        }
        return b.toString();
    }

    /** Lower is better: the file's own region, then USA, World, Europe, Brazil, Japan; extras (Rev, Beta) last. */
    private static int regionRank(String name, String region) {
        int open = name.indexOf('('), close = open < 0 ? -1 : name.indexOf(')', open);
        String r = close > open ? name.substring(open + 1, close) : "";
        int rank;
        if (region != null && r.equals(region)) rank = 0;
        else if (r.equals("USA")) rank = 1;
        else if (r.equals("World")) rank = 2;
        else if (r.startsWith("USA")) rank = 3;
        else if (r.startsWith("Europe")) rank = 4;
        else if (r.equals("Brazil")) rank = 5;
        else if (r.startsWith("Japan")) rank = 6;
        else rank = 7;
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.contains("(beta") || lower.contains("(proto") || lower.contains("(demo") || lower.contains("(sample")
                || lower.contains("(pirate") || lower.contains("(unl")) rank += 20;
        return rank * 10 + Math.max(0, name.split("\\(").length - 2);
    }

    /** The region a file's name gives, in No-Intro's words, or null. */
    static String regionOf(String base) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\(([^)]*)\\)").matcher(base);
        while (m.find()) {
            switch (m.group(1).trim().toUpperCase(Locale.ROOT)) {
                case "U": case "US": case "USA": return "USA";
                case "E": case "EU": case "EUR": case "EUROPE": return "Europe";
                case "J": case "JP": case "JAP": case "JPN": case "JAPAN": return "Japan";
                case "UE": case "JU": case "JUE": case "USA, EUROPE": return "USA, Europe";
                case "W": case "WORLD": return "World";
                case "B": case "BR": case "BRAZIL": return "Brazil";
                default: break;
            }
        }
        return null;
    }

    /**
     * The names libretro-thumbnails may use for a file: as it is, then in No-Intro's form ("Super Mario World (U) [!]"
     * is "Super Mario World (USA)" there).
     */
    static List<String> coverNames(String base) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        names.add(base);
        String region = regionOf(base);
        String title = Consoles.cleanName(base + ".x");
        if (region != null) names.add(title + " (" + region + ")");
        // Other regions come from the closest-title search, which ranks the file's own region first, then USA
        return new ArrayList<>(names);
    }
}
