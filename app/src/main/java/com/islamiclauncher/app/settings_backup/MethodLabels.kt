package com.islamiclauncher.app.settings_backup

import com.islamiclauncher.app.core.tr
import com.islamiclauncher.app.prayer_engine.Method

internal fun android.content.Context.methodName(method: Method): String = when (method) {
        Method.MWL -> tr("Muslim World League", "Всемирная мусульманская лига", "Лигаи ҷаҳонии мусулмонон")
        Method.MAKKAH -> tr("Umm al-Qura (Makkah)", "Умм аль-Кура (Мекка)", "Уммулқуро (Макка)")
        Method.EGYPT -> tr("Egyptian General Authority", "Египетская генеральная ассамблея", "Идораи кулли Миср")
        Method.KARACHI -> tr("University of Islamic Sciences, Karachi", "Университет исламских наук, Карачи", "Донишгоҳи улумии исломӣ, Карочӣ")
        Method.ISNA -> tr("ISNA (North America)", "ISNA (Северная Америка)", "ISNA (Амрикои Шимолӣ)")
        Method.DIYANET -> tr("Diyanet (approximation)", "Диянет (приближение)", "Диёнат (тахминӣ)")
        Method.ALGERIA -> tr("Algeria", "Алжир", "Алҷазоир")
        Method.MOROCCO -> tr("Morocco", "Марокко", "Марокаш")
        Method.TUNISIA -> tr("Tunisia", "Тунис", "Тунис")
        Method.JORDAN -> tr("Jordan", "Иордания", "Урдун")
        Method.OMAN -> tr("Oman (approximation)", "Оман (приближение)", "Умон (тахминӣ)")
        Method.LIBYA -> tr("Libya (approximation)", "Ливия (приближение)", "Либия (тахминӣ)")
        Method.JAKIM -> tr("JAKIM (Malaysia)", "JAKIM (Малайзия)", "JAKIM (Малайзия)")
        Method.MUIS -> tr("MUIS (Singapore)", "MUIS (Сингапур)", "MUIS (Сингапур)")
        Method.UOIF -> tr("UOIF (France)", "UOIF (Франция)", "UOIF (Фаронса)")
        Method.CENTRAL_ASIA -> tr("Central Asia / CIS (approximation)", "Средняя Азия / СНГ (приближение)", "Осиёи Марказӣ / ИДМ (тахминӣ)")
        Method.CUSTOM -> tr("Custom angles", "Пользовательские углы", "Кунҷҳои фармоишӣ")
    }
