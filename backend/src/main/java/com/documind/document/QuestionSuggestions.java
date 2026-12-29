package com.documind.document;

import java.util.*;
import java.util.regex.Pattern;

/** Grounded heading suggestions, without additional model requests. */
public final class QuestionSuggestions {
    private QuestionSuggestions() {}
    private static final Pattern SHORTCUT=Pattern.compile("(?im)^[\\t ]*Shortcut[\\t ]*#[\\t ]*(\\d{1,3})[\\t ]*[–—-][\\t ]*([^\\r\\n]{1,100})$");
    public static List<String> from(List<String> passages) {
        if(passages.isEmpty())return List.of();
        var shortcuts=new TreeMap<Integer,String>();
        for(String passage:passages) {
            var matcher=SHORTCUT.matcher(passage);
            while(matcher.find()) {
                int number=Integer.parseInt(matcher.group(1));String title=matcher.group(2).strip();
                if(number>0 && !title.isBlank())shortcuts.putIfAbsent(number,"What is Shortcut #"+number+" ("+title+")?");
            }
        }
        List<String> questions=new ArrayList<>();
        if(shortcuts.containsKey(13))questions.add(shortcuts.remove(13));
        for(String question:shortcuts.values()) {if(questions.size()==3)break;questions.add(question);}
        questions.add("Summarize the key points in these documents.");
        if(questions.size()==1)questions.add("What topics are covered in these documents?");
        return List.copyOf(questions);
    }
}
