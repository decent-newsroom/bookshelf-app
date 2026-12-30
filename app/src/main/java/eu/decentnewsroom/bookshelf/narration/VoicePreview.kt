package eu.decentnewsroom.bookshelf.narration

import java.util.Locale

/** Fixed listening samples. Opening a preview never needs a publication or reader selection. */
internal fun voicePreviewText(locale: Locale): String = when (locale.language) {
    "ar" -> "فتحت ليلى الكتاب. وفي الخارج، بدأ المطر يهطل بهدوء."
    "bg" -> "Анна отвори книгата. Навън тихо заваля дъжд."
    "cs" -> "Anna otevřela knihu. Venku začalo tiše pršet."
    "da" -> "Anna åbnede bogen. Udenfor begyndte det at regne stille."
    "de" -> "Anna schlug das Buch auf. Draußen begann es leise zu regnen."
    "el" -> "Η Άννα άνοιξε το βιβλίο. Έξω άρχισε να ψιχαλίζει."
    "en" -> "Anna opened the book. Outside, a gentle rain began to fall."
    "es" -> "Ana abrió el libro. Afuera empezó a llover suavemente."
    "et" -> "Anna avas raamatu. Väljas hakkas vaikselt vihma sadama."
    "fi" -> "Anna avasi kirjan. Ulkona alkoi sataa hiljalleen."
    "fr" -> "Anna ouvrit le livre. Dehors, une pluie fine se mit à tomber."
    "hi" -> "अन्ना ने किताब खोली। बाहर हल्की बारिश होने लगी।"
    "hr" -> "Ana je otvorila knjigu. Vani je počela padati sitna kiša."
    "hu" -> "Anna kinyitotta a könyvet. Odakint csendesen eleredt az eső."
    "id", "in" -> "Ana membuka buku itu. Di luar mulai turun hujan rintik-rintik."
    "it" -> "Anna aprì il libro. Fuori cominciò a piovere piano."
    "ja" -> "アンナは本を開きました。外では静かに雨が降り始めました。"
    "ko" -> "안나는 책을 펼쳤습니다. 밖에는 보슬비가 내리기 시작했습니다."
    "lt" -> "Ana atsivertė knygą. Lauke pradėjo tyliai lyti."
    "lv" -> "Anna atvēra grāmatu. Ārā sāka smidzināt lietus."
    "nl" -> "Anna sloeg het boek open. Buiten begon het zachtjes te regenen."
    "pl" -> "Anna otworzyła książkę. Na dworze zaczął padać drobny deszcz."
    "pt" -> "Ana abriu o livro. Lá fora começou a cair uma chuva fina."
    "ro" -> "Ana a deschis cartea. Afară a început să plouă mărunt."
    "ru" -> "Анна открыла книгу. За окном тихо пошёл дождь."
    "sk" -> "Anna otvorila knihu. Vonku začalo tíško pršať."
    "sl" -> "Ana je odprla knjigo. Zunaj je začelo rahlo deževati."
    "sv" -> "Anna öppnade boken. Utanför började det regna lätt."
    "tr" -> "Anna kitabı açtı. Dışarıda hafif bir yağmur başladı."
    "uk" -> "Анна розгорнула книжку. За вікном тихо пішов дощ."
    "vi" -> "An mở cuốn sách. Bên ngoài, trời bắt đầu mưa nhẹ."
    "zh" -> "安娜翻开了书。窗外，细雨轻轻地落了下来。"
    else -> locale.getDisplayLanguage(locale).ifBlank { "Voice preview" }
}
