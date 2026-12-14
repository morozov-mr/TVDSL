# Отчёт по бонусам: runtime `assert/assume` и POJO для множественного возврата

Реализованы два бонуса из [project_spec.md](https://github.com/nsu-fit/TVDSL/blob/main/project/project_spec.md):

1. **Runtime `assert/assume` по флагу** — `--runtime-asserts`.
2. **Record/POJO для множественного возврата** — `--record-results`.

Оба бонуса выключены по умолчанию. Без флагов байт-код и ABI совпадают с обязательной частью, поэтому все прежние проверки остаются в силе.

Выбор обусловлен двумя причинами. Оба бонуса не требуют внешних инструментов: VC/SMT и translation validation потребовали бы Z3, а модель стека — Spin/NuSMV, которых в окружении нет. Кроме того, оба бонуса затрагивают кодогенерацию без изменения синтаксиса языка.

## Использование

```powershell
$cp = 'target/project-check;lib/funny-runtime.jar'

# Проверки assert/assume включены: нарушение даёт AssertionError и код выхода 2
java -cp $cp org.example.FunnyCompiler run --runtime-asserts `
  examples/RuntimeChecks.funny RuntimeChecks target/bonus checked 3

# Без флага те же аннотации не влияют на выполнение
java -cp $cp org.example.FunnyCompiler run `
  examples/RuntimeChecks.funny RuntimeChecks target/bonus checked 3    # 4

# POJO-результаты: report возвращает класс RecordResults$report
java -cp $cp org.example.FunnyCompiler run --record-results `
  examples/RecordResults.funny RecordResults target/bonus report 9 2   # [2, 9, [2, 9]]
```

Флаги можно комбинировать. Они принимаются перед именем файла в командах `compile` и `run`. Неизвестный флаг `--xxx` даёт сообщение об использовании и код выхода `1`.

Программный API: `FunnyCompiler.compile(source, className, JvmBackend.Options)` возвращает словарь «имя класса → байты». Для обычного режима используется `JvmBackend.Options.DEFAULT`.

---

## Бонус 1. Runtime `assert/assume` по флагу

### Требование

> При включении вставлять проверки предикатов в байт-код (бросок исключения при нарушении), при выключении — не вставлять. С флагом нарушение `assert/assume` вызывает исключение, без флага — не влияет на выполнение (верификация при этом остаётся).

### Реализация

Проверка генерируется в `JvmBackend.MethodBody.runtimeCheck`. Для оператора `assert P;` или `assume P;` при включённом флаге выпускается последовательность:

```text
<вычислить P как 0/1>
ifne holds
new java/lang/AssertionError
dup
ldc "assert нарушен на L:C"      (или "assume нарушен на L:C")
invokespecial AssertionError.<init>(Object)V
athrow
holds:
```

Особенности:

- Предикат вычисляется той же кодогенерацией выражений, что и обычные условия. Поддерживаются сравнения, `and`, `or`, `not`, `->`, литералы `true`/`false`, арифметика и доступ к массивам.
- Используется конструктор `AssertionError(Object)`. Конструктор `AssertionError(String)` в JDK приватный, и вызов из сгенерированного кода привёл бы к `IllegalAccessError`. Этот случай обнаружен тестами и исправлен.
- Сообщение содержит позицию оператора в исходном файле, поэтому нарушение можно связать с аннотацией.
- `assume` проверяется так же, как `assert`. Для программы это означает, что путь выполнения, нарушающий предположение, прекращается исключением, а не молча продолжается.
- Статические проверки фронтенда (имена, типы, запись в параметры) выполняются независимо от флага. Флаг влияет только на байт-код.

### Что не проверяется во время выполнения

- Предикаты с **кванторами** (`forall`, `exists`) и **ссылками на формулы** (`assert positive(r);`) нельзя вычислить как обычное выражение. При включённом флаге компилятор выдаёт позиционную диагностику:
  `L:C: предикат с формулами или кванторами нельзя проверить во время выполнения`.
  Без флага такие аннотации по-прежнему принимаются и только проверяются статически.
- Контракты `requires`, `ensures` и `invariant` в этом бонусе не превращаются в проверки. Требование спецификации касается только `assert/assume`.

Ограничение с формулами сознательное: формула с параметром-массивом и кванторами потребовала бы генерации отдельных методов предикатов. Это выходит за рамки выбранного бонуса.

### Проверка

- `BonusRegression`: при выключенном флаге `checked(3)` возвращает `4`, `assumed(1)` — `2`; при включённом флаге те же вызовы бросают `AssertionError` с сообщениями `assert нарушен` и `assume нарушен`. Размер байт-кода с флагом больше.
- `BonusRegression`: квантор и ссылка на формулу в `assert` отклоняются с позицией при флаге и принимаются без флага.
- CLI-проверка в `verify-project.ps1`: `run --runtime-asserts checked 3` завершается с кодом `2`, в `stderr` есть `AssertionError`; без флага возвращается `4`.

---

## Бонус 2. Record/POJO для множественного возврата

### Требование

> Генерировать record/POJO-класс для функций с несколькими возвращаемыми значениями и использовать его вместо `int[]`. Критерий: корректный байт-код, вызывающая сторона распаковывает поля, тесты на функции с 2–3 возвратами.

### Реализация

Для каждой функции с несколькими возвратами при флаге `--record-results` генерируется отдельный публичный класс с именем `<Модуль>$<функция>`, например `RecordResults$report`.

Структура класса:

- `public final class` с суперклассом `Object`;
- `public final` поле на каждый результат с тем же именем, что в `returns`, и тем же JVM-типом (`int` или `ImmutableIntArray`);
- конструктор, принимающий все поля в порядке `returns`.

```text
public final class RecordResults$report {
  public final int lo;
  public final int hi;
  public final ImmutableIntArray log;
  public RecordResults$report(int, int, ImmutableIntArray);
}
```

Изменения в модуле:

- Сигнатура функции возвращает `RecordResults$report` вместо `int[]`. Остальные функции модуля не меняются.
- `return` создаёт объект: `new`, `dup`, загрузка результатов по слотам, `invokespecial <init>`, `areturn`.
- Кортежное присваивание `lo, hi = f(a, b)` вызывает `f` и для каждой цели выполняет `dup`, `getfield` и сохранение в локальную переменную. В конце стек очищается через `pop`.

Размещение классов: модульный класс остаётся `public final` и содержит все `public static` методы, как и требует ABI. Классы-результаты записываются отдельными `.class` в ту же папку. Загрузчик `FunnyRunner` знает обо всех классах модуля.

### Отличия от ABI по умолчанию

| Аспект | По умолчанию (`int[]`) | `--record-results` |
|---|---|---|
| Возврат нескольких значений | `int[]` | класс `Модуль$функция` |
| Элементы | только `int` | `int` и `int[]` (массивы через `ImmutableIntArray`) |
| Доступ в вызывающем коде | `iaload` по индексу | `getfield` по имени поля |
| Классов в выводе | 1 | 1 + по одному на функцию с несколькими возвратами |
| Печать в CLI | `[2, 9]` | `[2, 9]` для двух `int` полей; вложенный массив печатается как `[...]` |

Ограничение `int`-элементов из обязательного ABI при включённом флаге снимается, потому что POJO может хранить ссылки на массивы. Без флага ошибка сохраняется.

Класс не является `java.lang.Record` (не наследуется от него и не получает `equals`, `hashCode` и `toString`). Спецификация допускает «record/POJO», и такой вариант проще и не требует атрибута `Record` в class-файле. Если нужен настоящий `Record`, это отдельное расширение класса `recordClass`.

### Печать результата

`FunnyRunner.format` для объекта без `int`, `int[]` и `ImmutableIntArray` печатает публичные поля в порядке `getFields()` в виде `[поле1, поле2, ...]`. Порядок полей рефлексия не гарантирует формально, но HotSpot возвращает их в порядке объявления. Для строгой гарантии можно было бы хранить порядок отдельно; этого не сделано.

### Проверка

- `BonusRegression`: `order` (два результата), `split` (три результата `int`) и `report` (`int`, `int`, массив) при флаге возвращают `[2, 9]`, `[5, 6, 7]` и `[2, 9, [2, 9]]`. Для функции с несколькими результатами создаётся отдельный класс.
- `BonusRegression`: без флага модуль содержит один класс, а `report` с массивом в результатах по-прежнему отклоняется диагностикой `JVM ABI поддерживает множественный возврат только для результатов типа int`.
- `verify-project.ps1`: CLI `run --record-results report 9 2` выводит `[2, 9, [2, 9]]` и создаёт `RecordResults$report.class`. Байт-код проверяется при загрузке флагом `-Xverify:all`.
- Структура класса проверена `javap -p`: поля `public final`, конструктор с типами результатов.

---

## Изменённые файлы

| Файл | Изменение |
|---|---|
| `src/main/java/org/example/JvmBackend.java` | `Options`, `runtimeCheck`, класс-результат `recordClass`, вызов и возврат через POJO |
| `src/main/java/org/example/FunnyCompiler.java` | разбор флагов `--runtime-asserts` и `--record-results`, `compile(..., Options)`, запись нескольких классов |
| `src/main/java/org/example/FunnyRunner.java` | загрузка словаря классов, печать POJO-результатов |
| `src/test/java/org/example/BonusRegression.java` | новые проверки обоих бонусов |
| `examples/RuntimeChecks.funny`, `examples/RecordResults.funny` | демонстрационные программы |
| `verify-project.ps1` | запуск `BonusRegression` и CLI-проверок флагов |
| `README.md`, `ReportFIN.md` | документация и уточнение границ |

## Результаты прогона

```text
runtime asserts off: assertions are not compiled [OK]
runtime asserts on: violations throw AssertionError [OK]
runtime asserts: quantifier predicates are reported when checks are enabled [OK]
record results: POJO fields are unpacked and printed in order [OK]
record results off: int[] ABI and its diagnostics are unchanged [OK]
Bonus checks passed: runtime assert/assume flag, record results.
Bonus CLI checks passed: --runtime-asserts and --record-results.
```

Полный прогон `verify-project.ps1` на JDK 26 завершается с кодом `0`. Обязательные проверки T0/T1, FIN, HW6 (598 случаев) и HW4 не изменились.

## Ограничения

- Runtime-проверки не покрывают кванторы и формулы; это отмечено диагностикой.
- `requires`, `ensures`, `invariant` не проверяются во время выполнения.
- POJO не является `java.lang.Record`.
- Порядок полей при печати опирается на поведение HotSpot.
- VC/SMT, translation validation, модель стека и альтернативные платформы в этом отчёте не реализованы.
