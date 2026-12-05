package com.etherstories.ecosui.client;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Local application date plus the server's cumulative publication number. */
final class DefinitionRevision {
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("ddMMyy",Locale.ROOT);
    private static final DateTimeFormatter RELEASE_DATE=DateTimeFormatter.ofPattern("ddMM",Locale.ROOT);
    private DefinitionRevision(){}
    static boolean valid(String sequence){
        try{return sequence!=null&&sequence.matches("[1-9][0-9]{0,18}")&&Long.parseLong(sequence)>0;}
        catch(NumberFormatException ex){return false;}
    }
    static String format(String sequence,LocalDate applied,LocalDate published){
        return valid(sequence)&&applied!=null?DATE.format(applied)+"."+sequence+"."+(published==null?"----":RELEASE_DATE.format(published)):"—";
    }
    static LocalDate parseDate(String value){
        try{return LocalDate.parse(value);}catch(RuntimeException ex){return null;}
    }
    static LocalDate appliedDate(String oldHash,String oldSequence,LocalDate oldDate,String hash,String sequence,LocalDate today){
        if(!valid(sequence))return null;
        return oldDate!=null&&hash.equals(oldHash)&&sequence.equals(oldSequence)?oldDate:today;
    }
}
