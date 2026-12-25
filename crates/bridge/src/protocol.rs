//! Протокол между Java и движком: единственное его описание.
//!
//! - [`Order`] — приказ миру. Java пишет их подряд в один буфер, движок исполняет по порядку.
//! - [`Question`] — вопрос, ответ нужен сразу.
//! - Записи (`record!`) — то, что движок отвечает: их читает Java.
//!
//! Классы Java пишет `cargo run -p bridge --bin java`, руками их не правят. Отпечаток описания ([`stamp`]) есть в обеих
//! половинах: движок с чужим протоколом не запустится, а не прочитает мусор.

use crate::wire::{Boxes, Broken, Cells, Mask, Reader, Wire};
use kernel::fixed::Point;
use kernel::rot::{Pose, Quat};
use kernel::section::Packed;
use solver::small::V3;

/// Описание сообщения или записи.
pub struct Note {
    pub name: &'static str,
    /// Номер; у записей его нет.
    pub code: u8,
    pub about: &'static str,
    /// Имя, вид, пояснение.
    pub fields: &'static [(&'static str, &'static str, &'static str)],
}

macro_rules! messages {
    ($(#[$top:meta])* $kind:ident, $notes:ident { $($(#[doc = $about:literal])* $name:ident = $code:literal { $($(#[doc = $what:literal])* $field:ident: $type:ty),* $(,)? })* }) => {
        $(#[$top])*
        #[derive(Clone, Debug, PartialEq)]
        pub enum $kind {
            $($(#[doc = $about])* $name { $($(#[doc = $what])* $field: $type),* }),*
        }

        pub const $notes: &[Note] = &[$(Note {
            name: stringify!($name),
            code: $code,
            about: concat!($($about),*),
            fields: &[$((stringify!($field), <$type as Wire>::NAME, concat!($($what),*))),*],
        }),*];

        impl $kind {
            /// Содержимое сообщения с этим номером. Лишние байты — тоже отказ.
            pub fn read(code: u8, mut from: Reader) -> Result<$kind, Broken> {
                let found = match code {
                    $($code => $kind::$name { $($field: Wire::read(&mut from)?),* },)*
                    _ => return Err(Broken),
                };
                if from.is_empty() { Ok(found) } else { Err(Broken) }
            }

            /// Номер, длина и содержимое.
            pub fn write(&self, to: &mut Vec<u8>) {
                let start = to.len();
                to.extend_from_slice(&[0; 4]);
                #[allow(unused_variables)]
                let code: u8 = match self {
                    $($kind::$name { $($field),* } => { $($field.write(to);)* $code })*
                };
                let head = ((to.len() - start - 4) as u32) << 8 | code as u32;
                to[start..start + 4].copy_from_slice(&head.to_le_bytes());
            }

            pub fn name_of(code: u8) -> &'static str {
                match code { $($code => stringify!($name),)* _ => "неизвестный" }
            }
        }
    };
}

macro_rules! records {
    ($notes:ident { $($(#[doc = $about:literal])* $name:ident { $($(#[doc = $what:literal])* $field:ident: $type:ty),* $(,)? })* }) => {
        $(
            $(#[doc = $about])*
            #[derive(Clone, Copy, Debug, PartialEq)]
            pub struct $name { $($(#[doc = $what])* pub $field: $type),* }

            impl Wire for $name {
                const NAME: &'static str = stringify!($name);

                fn read(from: &mut Reader) -> Result<Self, Broken> {
                    Ok($name { $($field: Wire::read(from)?),* })
                }

                fn write(&self, to: &mut Vec<u8>) {
                    $(self.$field.write(to);)*
                }
            }
        )*

        pub const $notes: &[Note] = &[$(Note {
            name: stringify!($name),
            code: 0,
            about: concat!($($about),*),
            fields: &[$((stringify!($field), <$type as Wire>::NAME, concat!($($what),*))),*],
        }),*];
    };
}

messages! {
    /// Приказ миру.
    Order, ORDERS {
        /// Что движок знает о состоянии блока. Приходит раньше первой секции с ним.
        State = 1 {
            /// Номер в `Block.BLOCK_STATE_REGISTRY`.
            state: u32,
            boxes: Boxes,
            /// Трение; у пары блоков — меньшее из двух.
            friction: f32,
            /// Доля скорости, которую возвращает удар; у пары — большая.
            bounce: f32,
            /// Сколько держит липкая грань, кПа; у пары — большее. 0 — не липнет.
            stick: f32,
            /// кДж, которые поглощает блок, разрушаясь.
            strength: f32,
            /// кг
            mass: f32,
            /// Вид жидкости, 0 — нет.
            fluid: u8,
            /// `FluidState.getAmount`.
            amount: u8,
            /// `FlowingFluid.FALLING`.
            falling: bool,
            /// `BlockState.blocksMotion`.
            solid: bool,
            /// Жидкость сюда не заходит, хотя форма пропустила бы.
            tight: bool,
            /// Соседние блоки держатся за него, хотя формы у него сейчас нет: открытая калитка.
            binds: bool,
        }
        /// Жидкость номер `kind`.
        Liquid = 2 {
            kind: u8,
            /// кг в блоке
            density: f32,
            /// Во сколько раз тормозит сильнее обычной жидкости той же плотности.
            drag: f32,
            /// Скорость течения, блоков/с.
            flow: f32,
            /// Медленнее этого тормозит как вязкая, блоков/с.
            calm: f32,
        }
        /// Воздух измерения.
        Air = 3 {
            /// кг в блоке на высоте `sea`; 0 — воздуха нет.
            density: f32,
            drag: f32,
            sea: f32,
            /// Доля плотности, теряемая на блок высоты.
            thinning: f32,
            /// Блоков в секунду.
            wind: V3,
        }
        /// Тяготение, блоков/с².
        Gravity = 4 { value: f32 }
        /// Таблица блоков сменилась посреди игры: пересчитать все секции. Секции с особыми массами прислать следом.
        Refresh = 5 {}
        /// Ломаются ли блоки от ударов.
        Breaks = 6 { on: bool }
        /// Какие блоки секции удар не ломает: земля под чужой защитой. Прежний ответ о ней забывается, а вместе с секцией
        /// рельефа или с телом — и этот.
        Spare = 7 {
            /// Чья секция; 0 — рельефа.
            body: u64,
            at: [i32; 3],
            cells: Mask,
        }
        /// Стена вокруг мира: наружу тел не выпускает, а внутрь впускает.
        Border = 8 {
            /// 0 — граница, поставленная в игре, 1 — последний край.
            number: u8,
            /// Границы блоков. Наименьшее число снизу и наибольшее сверху — стены с этой стороны нет.
            low: [i32; 3],
            high: [i32; 3],
        }

        /// Секция рельефа.
        Terrain = 10 {
            /// Номер секции, `SectionPos`.
            at: [i32; 3],
            states: Packed,
            placed: Cells<Boxes>,
        }
        /// Секции рельефа больше нет: чанк выгружен.
        Forget = 11 { at: [i32; 3] }

        /// Новое тело. Номер выдаёт Java: поколение в старших 32 битах, место в младших.
        Body = 20 {
            body: u64,
            /// Двигают ли его силы; иначе только игра.
            free: bool,
            /// Где в мире его нулевой угол.
            pose: Pose,
        }
        Remove = 21 { body: u64 }
        /// Секция тела; `at` — её номер от нуля тела. Пустая секция просто исчезает.
        Section = 22 {
            body: u64,
            at: [i32; 3],
            states: Packed,
            placed: Cells<Boxes>,
            masses: Cells<f32>,
        }
        /// Поставить тело в другое место. Пути между местами нет, стоящие на нём не едут.
        Place = 23 { body: u64, pose: Pose }
        /// Перевести тело в новую позу за тик: стоящие на нём едут, стены толкают.
        Move = 24 { body: u64, pose: Pose }
        /// Задать скорости: блоков/с и радиан/с.
        Motion = 25 { body: u64, velocity: V3, spin: V3 }
        /// Сменить, кто двигает тело.
        Free = 26 { body: u64, free: bool }
        /// Удар: импульс, кг·блок/с, в точке мира.
        Strike = 27 { body: u64, impulse: V3, point: Point }
        /// Сила, Н, в точке мира на весь ближайший тик.
        Push = 28 { body: u64, force: V3, point: Point }
        /// Момент, Н·м, на весь ближайший тик.
        Twist = 29 { body: u64, torque: V3 }
        /// Множитель тяготения тела.
        Weight = 30 { body: u64, gravity: f32 }
        /// Прибавить `water` блоков жидкости в отсек, где лежит клетка тела; меньше нуля — убавить. Чужая жидкость не нальётся.
        Pour = 31 { body: u64, cell: [i32; 3], kind: u8, water: f32 }
        /// Существо массой `mass` кг шло со скоростью `velocity` и остановилось о блок с нормалью `normal`.
        Tread = 32 { body: u64, point: Point, normal: V3, velocity: V3, mass: f32 }
        /// Остановить тело или отпустить. Остановленное стоит, где стоит, а скорость помнит.
        Hold = 33 { body: u64, held: bool }
        /// Тело — кусок, отвалившийся от `from`: каждый его блок летит дальше, как летел. Давать после его секций.
        Inherit = 34 { body: u64, from: u64 }
        /// Проверить, не распалось ли тело, даже если блоков из него не вынимали.
        Doubt = 35 { body: u64 }
        /// Эти клетки секции тела сухие, хотя стена отсека уже пробита: вода туда ещё не дошла, когда мир сохранили. Давать
        /// сразу после секций нового тела.
        Dry = 36 { body: u64, at: [i32; 3], cells: Mask }
        /// Беречь: пока так, удары не ломают ни это тело, ни то, во что оно упёрлось.
        Gentle = 37 { body: u64, on: bool }

        /// Новый шарнир. Номер выдаёт Java, как у тел.
        Joint = 40 {
            joint: u64,
            /// Тело первого конца; 0 — мир.
            a: u64,
            /// Точка и поворот на нём.
            a_point: Point,
            a_turn: Quat,
            b: u64,
            b_point: Point,
            b_turn: Quat,
            /// Свободные оси: биты сдвигов x, y, z и поворотов x, y, z первого конца. Остальные заперты.
            loose: u8,
            /// Сталкиваются ли соединённые тела.
            collide: bool,
        }
        /// Пределы оси: блоков или радиан.
        Limit = 41 { joint: u64, axis: u8, low: f32, high: f32 }
        /// Отпустить или запереть ось.
        Loose = 42 { joint: u64, axis: u8, free: bool }
        /// Мотор: держит скорость оси, не прикладывая больше `most` (Н или Н·м).
        Motor = 43 { joint: u64, axis: u8, speed: f32, most: f32 }
        /// Пружина к положению `to`.
        Spring = 44 { joint: u64, axis: u8, to: f32, stiffness: f32, damping: f32, most: f32 }
        /// Снять привод с оси.
        Idle = 45 { joint: u64, axis: u8 }
        /// От какой силы (Н) и какого момента (Н·м) шарнир ломается.
        Strength = 46 { joint: u64, force: f32, torque: f32 }
        Detach = 47 { joint: u64 }
    }
}

messages! {
    /// Вопрос миру.
    Question, QUESTIONS {
        /// Шаг существа. Ответ: `Tread`, число задетых блоков и по `Bump` на каждый.
        Walk = 1 {
            who: Walker,
            motion: V3,
            /// От какой точки отсчитаны коробки рельефа.
            base: Point,
            boxes: Vec<[V3; 2]>,
            /// Сквозь какие тела он проходит, только толкая их плечом: игрок сделал этот шаг у себя, где они стояли иначе.
            through: Vec<u64>,
        }
        /// Конструкции сдвинулись: куда уехало или куда вытолкнуто существо. Ответ — как у шага.
        Carry = 2 {
            who: Walker,
            /// Куда за тик несло того, кто в воздухе, блоков.
            drift: V3,
            base: Point,
            boxes: Vec<[V3; 2]>,
        }
        /// Какие тела есть в этой коробке мира. Ответ: число и номера.
        Near = 3 { low: Point, high: Point }
        /// Что известно о теле. Ответ: есть ли оно и `BodyView`.
        Body = 4 { body: u64 }
        /// Отсеки тела: места внутри, куда вода снаружи не попадёт. Ответ: число и по `RoomView` на каждый.
        Rooms = 5 {
            body: u64,
            /// Нужны ли и сами клетки. Тогда за отсеками — число секций, а в каждой: её номер от нуля тела (`cell`), число строк
            /// и по записи на строку: какая (`byte`, `y·16 + z`), клетки в ней (`short`, младший бит — x = 0) и чьи они (`int`).
            /// −1 вместо отсека — блок, который воду не пускает.
            cells: bool,
        }
        /// Что сейчас с шарниром. Ответ: есть ли он и `JointView`.
        Joint = 6 { joint: u64 }
        /// Нет ли в коробке мира блоков конструкций. Ответ: 1 — свободно. Место для существа так не проверить: в осях конструкции оно
        /// прямое, и там его видит сама игра.
        Fits = 7 { low: Point, high: Point }
        /// Насколько тело поддаётся толчку в этой точке мира вдоль этого направления. Ответ: 1/кг, 0 — тела нет.
        Yields = 8 { body: u64, at: Point, along: V3 }
    }
}

records! {
    RECORDS {
        /// Существо.
        Walker {
            /// Середина подошвы.
            feet: Point,
            width: f32,
            height: f32,
            /// На ступень не выше этой поднимается само.
            step: f32,
            footing: Footing,
            spine: Spine,
        }
        /// С какой конструкцией существо живёт и как в ней держится.
        Spine {
            /// 0 — ни с какой.
            body: u64,
            /// Вдоль какой её стороны вытянуто: −x, −y, −z, +x, +y, +z.
            side: u8,
        }
        /// Опора под ногами.
        Footing {
            /// 0 — в воздухе, 1 — рельеф, 2 — тело.
            on: u8,
            body: u64,
            block: [i32; 3],
            normal: V3,
            /// Середина подошвы в координатах тела.
            local: Point,
        }
        /// Где существо оказалось.
        Tread {
            feet: Point,
            footing: Footing,
            spine: Spine,
            /// На сколько за последний тик сдвинулось место, где оно стоит. Того, кто в воздухе, — куда несёт дальше.
            drift: V3,
            /// Только у переноса: в какой коробке мира ему понадобился рельеф. Дали меньше — надо спросить ещё раз, дав хотя бы это.
            low: Point,
            high: Point,
        }
        /// Чего оно коснулось сбоку или головой.
        Bump {
            /// 0 — рельеф.
            body: u64,
            block: [i32; 3],
            normal: V3,
            /// На сколько за последний тик эта стена сдвинулась к существу, блоков.
            speed: f32,
            /// Насколько она поддаётся толчку, 1/кг.
            yields: f32,
        }
        BodyView {
            pose: Pose,
            velocity: V3,
            spin: V3,
            mass: f32,
            /// Центр масс в координатах тела.
            center: Point,
            free: bool,
            asleep: bool,
        }
        RoomView {
            /// Блоков места.
            volume: f32,
            kind: u8,
            /// Блоков жидкости.
            water: f32,
            /// Высота её поверхности в мире, если она есть.
            surface: i64,
            /// Пробит.
            leaky: bool,
        }
        JointView {
            /// Где второй конец относительно первого: сдвиг и поворот.
            shift: V3,
            swing: V3,
            /// С какой силой и моментом шарнир держит второе тело, в осях мира.
            force: V3,
            torque: V3,
        }

        /// Начало отчёта о тике. За ним списки, каждый — число и записи: `Moved`, `Filled`, `Struck`, `Smashed`, `Cracked`, `Loose`,
        /// `Snapped`, нужные секции рельефа (`cell`), забытые секции рельефа (`cell`), сообщения о неполадках (длина и текст).
        Head {
            tick: u64,
            /// Сколько микросекунд считался.
            micros: u32,
            awake: u32,
            asleep: u32,
            groups: u32,
            /// Тел, которые ждут загрузки мира.
            waiting: u32,
            /// Групп, расчёт которых оборвался.
            failed: u32,
            /// Групп, у которых работы было больше, чем отпущено на тик: они прожили не весь тик.
            slowed: u32,
            /// Решений, которые не сошлись.
            unsolved: u32,
            contacts: u32,
        }
        /// Тело, у которого что-то сменилось.
        Moved {
            body: u64,
            pose: Pose,
            /// Скорость центра масс, блоков/с, и вращение, рад/с.
            velocity: V3,
            spin: V3,
            /// кг.
            mass: f32,
            /// Центр масс в осях тела, от его нуля.
            center: Point,
            asleep: bool,
            /// Номер корпуса. Сменился — отсеки другие, их даст вопрос `Rooms`. 0 — корпус ещё не искали.
            hull: u32,
            /// Есть ли вода вокруг или внутри: иначе до отсеков пока никому дела нет.
            soaked: bool,
        }
        /// Отсек с жидкостью у тела из `Moved`. О каком не сказано, в том сухо.
        Filled {
            body: u64,
            room: u32,
            kind: u8,
            /// Блоков жидкости.
            water: f32,
            /// Высота её поверхности в мире.
            surface: i64,
        }
        /// Удар двух тел за тик: место, блоки и скорость — у самого сильного из касаний, импульс и энергия — у всех вместе.
        Struck {
            a: u64,
            /// 0 — рельеф, −1 — граница мира.
            b: u64,
            block_a: [i32; 3],
            block_b: [i32; 3],
            point: Point,
            /// От `b` к `a`.
            normal: V3,
            /// кг·блок/с
            impulse: f32,
            /// Скорость сближения.
            speed: f32,
            /// Сколько энергии удар отнял у тел за тик, Дж: и той, что ушла в сломанные блоки.
            energy: f32,
        }
        /// Блок, сломанный ударом. У движка его уже нет. Игра против — пришлёт секцию заново, и он вернётся.
        Smashed {
            /// Чей он; 0 — рельефа.
            body: u64,
            block: [i32; 3],
            /// Обо что сломался; 0 — о рельеф, −1 — о границу мира.
            by: u64,
            /// Скорость сближения.
            speed: f32,
        }
        /// Блок, который удар повредил.
        Cracked {
            /// 0 — рельеф.
            body: u64,
            block: [i32; 3],
            /// Какая доля прочности уже потрачена.
            part: f32,
        }
        /// Кусок, который больше ничем не держится за тело. За записью — `parts` его секций: номер от нуля тела (`cell`) и 256
        /// строк по 16 клеток (`short`), строка `y·16 + z`, младший бит — x = 0.
        Loose {
            body: u64,
            /// Блоков в нём.
            count: u32,
            parts: u32,
        }
        /// Сломанный шарнир: его уже нет.
        Snapped { joint: u64, force: V3, torque: V3 }

        /// Мир при создании.
        Settings {
            gravity: f32,
            /// Высоты мира в секциях, `bottom..top`.
            bottom: i32,
            top: i32,
            /// Проверять законы физики после каждого решения.
            laws: bool,
            /// Ломаются ли блоки от ударов.
            breaks: bool,
            /// Сколько потоков; 0 — решит движок.
            threads: u32,
        }
    }
}

/// Отпечаток описания: имена, номера и виды всех полей по порядку.
pub fn stamp() -> u64 {
    let mut hash = 0xCBF2_9CE4_8422_2325u64;
    let mut eat = |text: &str| {
        for byte in text.bytes().chain([0]) {
            hash = (hash ^ byte as u64).wrapping_mul(0x100_0000_01B3);
        }
    };
    for notes in [ORDERS, QUESTIONS, RECORDS] {
        for note in notes {
            eat(note.name);
            eat(&note.code.to_string());
            for (name, kind, _) in note.fields {
                eat(name);
                eat(kind);
            }
        }
        eat("");
    }
    hash
}
