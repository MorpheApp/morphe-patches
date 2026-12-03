/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.learning;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Function words that never say what a video is about, for the languages that are most common in
 * feeds. Words in other languages are handled by the document frequency weight of
 * {@link LearningEngine}, which needs no list.
 * <p>
 * One set holds every language. A word that is a normal word in English (such as "son" in Spanish)
 * is left out, because English titles are mixed into feeds of every language.
 * <p>
 * No Android imports, so this can be unit tested.
 */
final class StopWords {

    private static final String ENGLISH = "the and for with this that from you your are was how what why who when "
            + "where not but all can will has have had its our out now new official video videos full episode "
            + "part best top more most just into than then them they";

    // Hindi in Devanagari. Words under three characters are dropped by the tokenizer already.
    private static final String HINDI = "क्या कैसे कौन क्यों कहाँ कब लिए साथ बहुत यह यहाँ वह वो उसे उसका उसकी उनके अपने अपना "
            + "अपनी हमारे तुम आप हम मैं नहीं नही और लेकिन भी जो जब तब अब फिर सब कुछ सबसे वाला वाली वाले रहा रही रहे "
            + "गया गई गए गयी किया करना करने करें करो होगा होगी होंगे हुआ हुई हुए हैं";

    // Hindi, Urdu and Punjabi written in Latin letters, as titles often are.
    private static final String HINGLISH = "hai hain kya kaise kyun kyu liye mein hum tum aap bahut sab kuch abhi phir wala "
            + "wali wale karo kiya raha rahi rahe tha thi hota hoga hogi gaya gayi nahi nahin aur yeh woh bhi batao "
            + "dekho dekhiye iss uss unka unki unke apna apni apne";

    private static final String SPANISH = "los las del una unos unas por con para como pero muy este esta estos estas "
            + "más qué cómo cuando donde porque sobre entre sin desde hasta también todo todos todas";

    private static final String PORTUGUESE = "dos das uma uns umas para com não por como mais mas muito este esta esse "
            + "essa isso você seu sua meu minha são pra quando onde porque sobre entre sem desde também todo todos";

    private static final String FRENCH = "les des une pour avec dans sur pas aux cette qui que comment pourquoi mais très "
            + "plus tout tous toutes sont être avoir fait aussi chez sans sous entre vers";

    private static final String GERMAN = "der die das und ist mit den dem ein eine einen nicht ich wir sie von für auf "
            + "auch wie was warum mein meine bei nach aus oder aber sehr über noch nur alle alles wird sind wurde";

    private static final String ITALIAN = "gli della dello delle degli che per con non sono come perché più nel nella "
            + "questo questa quello quella tutto tutti anche dei del alla alle";

    private static final String INDONESIAN = "yang dan dari ini itu untuk dengan tidak ada saya aku kamu kita cara apa bisa "
            + "akan sudah juga dalam pada jadi lagi buat sama kalau karena atau lebih semua banyak";

    private static final String TURKISH = "bir bu ile için çok ben sen biz nasıl neden gibi daha var yok olan ama şu "
            + "tüm hepsi sadece ancak veya değil kadar sonra önce";

    private static final String RUSSIAN = "это как что для при все его она они был была были быть или так уже еще "
            + "только когда если чтобы между после перед тоже очень этот эта эти";

    private static final String ARABIC = "هذا هذه ذلك التي الذي على الى إلى من في عن مع كل هل كيف ماذا لماذا أين متى "
            + "كان كانت يكون ليس لكن أو ثم قد بعد قبل عند بين";

    private static final String BENGALI = "এই সেই একটি এবং কিন্তু জন্য সাথে থেকে করে হয় হয়েছে নয় কেন কি কীভাবে কোন আমার তোমার";

    private static final Set<String> ALL = new HashSet<>();

    static {
        for (String list : new String[]{ENGLISH, HINDI, HINGLISH, SPANISH, PORTUGUESE, FRENCH, GERMAN, ITALIAN,
                INDONESIAN, TURKISH, RUSSIAN, ARABIC, BENGALI}) {
            ALL.addAll(Arrays.asList(list.split(" ")));
        }
    }

    static boolean contains(String word) {
        return ALL.contains(word);
    }

    private StopWords() {
    }
}
