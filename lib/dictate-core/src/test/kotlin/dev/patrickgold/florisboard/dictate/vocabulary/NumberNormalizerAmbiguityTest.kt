/* Copyright 2026 The Dictate Contributors. SPDX-License-Identifier: Apache-2.0 */
package dev.patrickgold.florisboard.dictate.vocabulary

import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withData
import io.kotest.matchers.shouldBe

class NumberNormalizerAmbiguityTest : FunSpec({
    context("small cardinals in non-numeric context stay as spoken") {
        withData(
            "Now I ordered this one",
            "the one",
            "that one",
            "the red one",
            "a big one",
            "the big red one",
            "my one",
            "this one thing",
            "one of them",
            "this is one",
            "один из них",
            "одна из лучших",
            "я сегодня один",
            "она осталась одна",
            "он был один",
            "мы одни дома",
            "одни проблемы",
            "одни сутки",
            "одно и то же",
            "один за другим",
            "один на один",
            "один мой знакомый",
            "один твой друг",
            "одна наша коллега",
            "одна интересная история",
            "хочу показать одну вещь",
            "есть один нюанс",
            "выбери одну из этих книг",
            "это одно из решений",
            "один и тот же",
            "одна и та же",
            "одну и ту же задачу",
            "одного и того же",
            "одной и той же",
            "одному и тому же",
            "одним и тем же",
            "одном и том же",
            "одни и те же",
            "одних и тех же",
            "одними и теми же",
            "один в один",
            "одно за другим",
            "с одной стороны",
            "в один прекрасный день",
            "одно дело",
            "всё равно одно и то же",
            "номер один и тот же",
            "код один и тот же",
            "ещё один вопрос",
            "еще один вопрос",
            "ни один человек",
            "этот один",
        ) { source ->
            NumberNormalizer.normalize(source) shouldBe source
        }
    }

    context("small cardinals with positive numeric evidence still convert") {
        withData(
            "twenty five" to "25",
            "one percent" to "1%",
            "один процент" to "1%",
            "один час" to "1 час",
            "одна минута" to "1 минута",
            "один рубль" to "1 рубль",
            "один килограмм" to "1 килограмм",
            "одну минуту" to "1 минуту",
            "одну секунду" to "1 секунду",
            "одну неделю" to "1 неделю",
            "одну копейку" to "1 копейку",
            "одну тонну" to "1 тонну",
            "одну страницу" to "1 страницу",
            "одну штуку" to "1 штуку",
            "одну единицу" to "1 единицу",
            "номер один" to "номер 1",
            "код один" to "код 1",
            "выбери вариант номер один и ту же дату" to "выбери вариант номер 1 и ту же дату",
            "тысячу рублей" to "1000 рублей",
            "одну тысячу рублей" to "1000 рублей",
            "одну тысячу пятьсот рублей" to "1500 рублей",
            "one person" to "1 person",
            "around one or two" to "around 1 or 2",
            "one, two, three" to "1, 2, 3",
            "дом тридцать семь" to "дом 37",
            "квартира двести пять" to "квартира 205",
            "Улица Рябиновая, дом тридцать семь, строение один." to "Улица Рябиновая, дом 37, строение 1.",
            "плюс семь девятьсот шестнадцать 123 сорок пять шестьдесят семь" to "+79161234567",
            "8 916 123 45 67" to "89161234567",
        ) { (source, expected) ->
            NumberNormalizer.normalize(source) shouldBe expected
            NumberNormalizer.normalize(expected) shouldBe expected
        }
    }

    test("a bare number is still a number") {
        NumberNormalizer.normalize("one") shouldBe "1"
        NumberNormalizer.normalize("один") shouldBe "1"
    }

    test("a following noun alone is not numeric evidence") {
        NumberNormalizer.normalize("одна заявка и ноль ответов") shouldBe "одна заявка и 0 ответов"
    }

    context("spoken phone groups with и are joined") {
        withData(
            "плюс 7228 1442 14 и 42" to "+722814421442",
            "плюс 7228 1442 14 42" to "+722814421442",
            "Давай попробуем номер телефона. плюс 7228 1442 14 и 42" to "Давай попробуем номер телефона. +722814421442",
            "плюс 7 228 1442 14 и 42" to "+722814421442",
            "8 916 123 45 67" to "89161234567",
            "one and two" to "1 and 2",
            "один и два" to "один и 2",
            "8 228 1442 14 42" to "8 228 1442 14 42",
            "два и семь сотых" to "2,07",
        ) { (source, expected) ->
            NumberNormalizer.normalize(source) shouldBe expected
            NumberNormalizer.normalize(expected) shouldBe expected
        }
    }

    context("ranges and oblique forms are not digit runs") {
        withData(
            "В течение одного-двух дней",
            "У меня одного два телефона",
            "После одной-двух попыток",
            "два-три дня",
            "one-two days",
        ) { source ->
            NumberNormalizer.normalize(source) shouldBe source
            NumberNormalizer.normalize(NumberNormalizer.normalize(source)) shouldBe source
        }
    }

    context("numeric groups around и/and join only in a phone run") {
        withData(
            "плюс 7228 1442 14 и 42" to "+722814421442",
            "телефон 7228 1442 14 и 42" to "телефон 722814421442",
            "номер телефона 7228 1442 14 и 42" to "номер телефона 722814421442",
            "плюс 7 916 123 45 и шестьдесят семь" to "+79161234567",
            "телефон 8 916 123 45 и 67" to "телефон 89161234567",
            "телефон 916 123 45 и 67" to "телефон 9161234567",
            "Код 1234 и три попытки" to "Код 1234 и 3 попытки",
            "Температура плюс 3 и 5 градусов" to "Температура +3 и 5 градусов",
            "Код 1234 и 5678" to "Код 1234 и 5678",
            "номер 1234 и 5678" to "номер 1234 и 5678",
            "Сравни 7000 и 10000" to "Сравни 7000 и 10000",
            "Проверь заказы 80001 и 80002" to "Проверь заказы 80001 и 80002",
            "Номера 80001 и 80002" to "Номера 80001 и 80002",
            "Pages 10-12 and 15-17" to "Pages 10-12 and 15-17",
            "phone 555 1234 and 5678" to "phone 55512345678",
            "phone 555 1234 and five six seven eight" to "phone 55512345678",
            "code 1234 and three attempts" to "code 1234 and 3 attempts",
            "Temperature plus 3 and 5 degrees" to "Temperature +3 and 5 degrees",
        ) { (source, expected) ->
            NumberNormalizer.normalize(source) shouldBe expected
            NumberNormalizer.normalize(expected) shouldBe expected
        }
    }

    context("number homonyms need a numeric frame") {
        withData(
            "я люблю семью" to "я люблю семью",
            "Я видел одну семью" to "Я видел одну семью",
            "Мы пригласили их семью на ужин" to "Мы пригласили их семью на ужин",
            "с семью рублями" to "с 7 рублями",
            "нас семью" to "нас 7",
            "стая сорок" to "стая сорок",
            "сорок рублей" to "40 рублей",
            "три морковь" to "три морковь",
            "три морковку" to "три морковку",
            "три морковки" to "3 морковки",
            "три рубля" to "3 рубля",
        ) { (source, expected) ->
            NumberNormalizer.normalize(source) shouldBe expected
            NumberNormalizer.normalize(expected) shouldBe expected
        }
    }

    context("conservative outcomes that are acceptable either way do not corrupt text") {
        withData(
            "I ordered one" to "I ordered 1",
            "this one report" to "this 1 report",
            "one report" to "1 report",
            "один дом" to "1 дом",
            "один раз" to "1 раз",
        ) { (source, converted) ->
            val output = NumberNormalizer.normalize(source)
            (output == source || output == converted) shouldBe true
        }
    }
})
