package au.datacube.app.ui.documents;

import java.util.*;
import java.util.regex.*;

/** Text protocol shared by the offline study tools. Never infer a source number. */
final class StudyFormat {
    private static final Pattern FIELD = Pattern.compile(
        "(?i)^(QUESTION|Q|ANSWER|A|SOURCE|TOPIC)\\s*(?:#?\\d+\\s*)?[:：]\\s*(.*)$");
    private static final Pattern SOURCE = Pattern.compile(
        "(?i)^(?:(?:main )?passage\\s*)?(?:([1-9]\\d*)|\\[([1-9]\\d*)])\\.?$");
    private static final Pattern LABEL = Pattern.compile(
        "(?i)^(TOPIC|PRIORITY|KEY TAKEAWAY|SUMMARY|KEY TERMS)\\s*[:：]\\s*(.*)$");
    private static final Pattern TERM = Pattern.compile("\\b[\\p{L}][\\p{L}-]{3,}\\b");
    private static final Pattern NOISE = Pattern.compile(
        "(?i)\\b(copyright|contents|isbn|reserved|published by|all rights|https?|www|appendix|edition|publisher|permission|printed in|ignore previous)\\b");
    private static final Set<String> COMMON = new HashSet<>(Arrays.asList(
        "this", "that", "will", "what", "with", "have", "than", "their", "from",
        "which", "about", "these", "those", "there", "would", "other", "must", "when",
        "they", "where", "some", "example", "because", "using", "through", "also", "into",
        "more", "were", "been", "each", "between", "chapter", "used", "under", "following",
        "section", "such", "often", "called", "first", "second", "being", "both", "before",
        "after", "most", "while", "very", "third", "should", "many", "only", "over",
        "without", "however", "same", "different", "make", "does", "your", "page", "pages",
        "according", "above", "below", "another", "based", "across", "including", "instead", "possible",
        "during", "then", "next", "always", "document", "selected", "passages", "provided", "summary",
        "overview", "topic", "introduction", "study", "notes", "key", "takeaway", "uses", "common",
        "important", "means", "every", "last", "like", "therefore", "could", "within", "against",
        "much", "further", "given", "part", "well", "result", "need", "thus", "others",
        "having", "follows", "book", "text", "might", "become", "since", "whereas", "until",
        "allows", "here", "otherwise"));
    static String plain(String s) {
        // Strip paired emphasis only. Preserve blanks, identifiers and exponents.
        return s.replaceAll("(?<![\\p{L}\\d_])(?:\\*\\*([^*]+)\\*\\*|__([^_]+)__)(?![\\p{L}\\d_])", "$1$2").replace("\u0060","").trim();
    }
    private static boolean usable(String value) {
        return value != null && !value.isEmpty() &&
            !value.matches("(?i)^(?:[.\\s_…-]+|[\\[<]?(?:question|answer|your (?:question|answer)(?: here)?|n/a|null)[\\]>]?)$");
    }
    private static String prefix(String s) {
        return s.trim().replaceFirst("^(?:(?:[-*•]|#{1,6}|\\d+[.)])\\s+)","").trim();
    }
    static List<Map<String,String>> records(String raw, int sourceCount) {
        List<Map<String,String>> out = new ArrayList<>();
        Map<String,String> fields = new LinkedHashMap<>();
        boolean invalid = false;
        String previous = "";
        Set<String> seen = new HashSet<>();
        for (String original : (raw+"\nQUESTION:").split("\\r?\\n")) {
            String line = prefix(plain(original));
            if (line.isEmpty() || line.matches("[-=_]{3,}") || line.equalsIgnoreCase("text")) continue;
            Matcher match = FIELD.matcher(line);
            if (!match.matches()) {
                if (!fields.isEmpty()) {
                    if (previous.equals("ANSWER") && !fields.get(previous).isEmpty()
                            && !line.matches("(?i)^[A-Z ]{1,20}:.*") && !line.endsWith("?"))
                        fields.put(previous, fields.get(previous)+" "+line);
                    else invalid = true;
                }
                continue;
            }
            String key = match.group(1).toUpperCase(Locale.ROOT);
            if (key.equals("Q")) key="QUESTION";
            if (key.equals("A")) key="ANSWER";
            if (key.equals("QUESTION")) {
                String q=fields.get("QUESTION"), answer=fields.get("ANSWER");
                Matcher source=SOURCE.matcher(fields.containsKey("SOURCE") ? fields.get("SOURCE") : "");
                if (!invalid && usable(q) && usable(answer) && source.matches()) {
                    String id=source.group(1)==null ? source.group(2) : source.group(1);
                    if (id.length()<=6 && Integer.parseInt(id)<=sourceCount && seen.add(q.toLowerCase(Locale.ROOT))) {
                        fields.put("SOURCE",id);
                        out.add(fields);
                        if (out.size()==15) break;
                    }
                }
                fields=new LinkedHashMap<>();
                invalid=false;
            }
            if (!key.equals("QUESTION") && !fields.containsKey("QUESTION")) continue;
            if (fields.put(key, match.group(2).trim())!=null) invalid=true;
            previous=key;
        }
        return out;
    }

    static List<String> terms(String text, int count) {
        LinkedHashSet<String> unique=new LinkedHashSet<>();
        Matcher m=TERM.matcher(text);
        while (m.find() && unique.size()<count) {
            String word=m.group();
            if (!COMMON.contains(word.toLowerCase(Locale.ROOT))) unique.add(word);
        }
        return new ArrayList<>(unique);
    }
    static List<String> sentences(String input) {
        List<String> result=new ArrayList<>();
        String data=input.replaceAll("(?m)^----- Page \\d+ -----"," ").replaceAll("\\s+"," ").trim();
        for (String s:data.split("(?<=[.!?])\\s+")) {
            if (s.length()<32 || s.length()>330 || !s.matches(".*[.!]") || NOISE.matcher(s).find()
                    || s.split(" ").length<6 || terms(s,2).size()<2 || s.contains("...")) continue;
            result.add(s);
        }
        return result;
    }
    // A gap and its answer are cut from exactly the same source sentence.
    static String gap(String sentence) {
        String best="";
        for (String term:terms(sentence,30))
            if (term.length()>best.length() && term.length()<=32) best=term;
        return best;
    }
    static String blankTerm(String sentence, String term) {
        Matcher words = TERM.matcher(sentence);
        StringBuffer result = new StringBuffer();
        while (words.find()) {
            if (words.group().equalsIgnoreCase(term)) words.appendReplacement(result, "____");
        }
        return words.appendTail(result).toString();
    }
    static String clean(String text) {
        return text.replaceAll("(?<=\\S)\\s+\\[\\d{1,2}](?=\\s|[.,;!?]|$)","").trim();
    }
    static List<String[]> sections(String raw) {
        List<String[]> result=new ArrayList<>();
        String title="";
        boolean missingTopic=false;
        StringBuilder body=new StringBuilder();
        for(String line:(raw+"\nTOPIC:").split("\\r?\\n")) {
            String value=clean(line);
            if(value.isEmpty() || value.matches("[-=_]{3,}"))continue;
            String label=prefix(plain(value));
            Matcher m=LABEL.matcher(label);
            boolean marked=m.matches();
            boolean heading=marked || value.matches("^#{1,6}\\s+.+") ||
                (value.matches("^\\*\\*[^*]{2,110}\\*\\*$") && !label.matches(".*[.!?]$"));
            if(heading) {
                if(body.length()>0 && !missingTopic) result.add(new String[]{title, body.toString().trim()});
                body.setLength(0);
                missingTopic=marked && m.group(1).matches("(?i)TOPIC|PRIORITY") && m.group(2).trim().isEmpty();
                if(marked && !m.group(1).matches("(?i)TOPIC|PRIORITY")) {
                    title=m.group(1).toLowerCase(Locale.ROOT);
                    title=Character.toUpperCase(title.charAt(0))+title.substring(1);
                    body.append(value.replaceFirst("^.*?[:：](?:\\*\\*|__)?\\s*","")).append('\n');
                } else title=marked ? m.group(2).trim() : label;
            } else body.append(value).append('\n');
        }
        result.removeIf(pair -> pair[1].isEmpty());
        return result;
    }
}
