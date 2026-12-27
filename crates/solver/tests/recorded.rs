//! Задачи, снятые с настоящего движка: на них решатель однажды ошибся. Точный ответ посчитан отдельно, в двойной точности.

use solver::laws::{judge, outside};
use solver::newton::{Settings, Solver};
use solver::problem::{Allowed, Problem, Row};
use solver::small::V6;

struct Task {
    problem: Problem,
    masses: Vec<f32>,
    ties: Vec<(u32, u32)>,
    settings: Settings,
}

/// Строка файла — слово и числа. Дробные записаны своими битами: задача та же до последнего знака.
fn load(text: &str) -> Task {
    let bits = |w: &str| f32::from_bits(u32::from_str_radix(w, 16).unwrap());
    let mut task = Task { problem: Problem::default(), masses: Vec::new(), ties: Vec::new(), settings: Settings::default() };
    let mut group: Option<(Allowed, Vec<u32>, Vec<Row>, Vec<V6>)> = None;
    for line in text.lines().chain(["end"]) {
        let words: Vec<&str> = line.split_whitespace().collect();
        if matches!(words[0], "group" | "end") {
            if let Some((allowed, bodies, rows, arms)) = group.take() {
                task.problem.add(allowed, &bodies, &rows, &arms);
            }
        }
        let numbers = || words[1..].iter().map(|w| bits(w));
        match words[0] {
            // до какой уступки добирать нагрузку и сколько раундов
            "give" => (task.settings.give, task.settings.most_rounds) = (bits(words[1]), words[2].parse().unwrap()),
            "masses" => task.masses = numbers().collect(),
            "ties" => task.ties = words[1..].chunks(2).map(|c| (c[0].parse().unwrap(), c[1].parse().unwrap())).collect(),
            "free" => task.problem.free.push(numbers().collect::<Vec<_>>().try_into().unwrap()),
            // предел трения (меньше нуля — не опора) и тела
            "group" => {
                let grip = bits(words[1]);
                let allowed = if grip < 0.0 { Allowed::Ranges } else { Allowed::contact(grip) };
                group = Some((allowed, words[2..].iter().map(|w| w.parse().unwrap()).collect(), Vec::new(), Vec::new()));
            }
            "row" => {
                let v: Vec<f32> = words[1..7].iter().map(|w| bits(w)).collect();
                let row = Row { target: v[0], stiffness: v[1], impulse: v[2], push: 0.0, low: v[3], high: v[4], firm: words[7] == "1", soft: v[5] };
                group.as_mut().unwrap().2.push(row);
            }
            "arm" => group.as_mut().unwrap().3.push(numbers().collect::<Vec<_>>().try_into().unwrap()),
            "end" => {}
            other => panic!("{other}"),
        }
    }
    task
}

/// Железный блок в 7,9 т лежит на голове в 4,9 кг, а держат её моторы в 5 МН. Добирая нагрузку по прямой, решатель упирал моторы в предел,
/// лишнее оставалось в опоре, и блок подбрасывало на 6 блоков/с. На самом деле он стоит.
#[test]
fn a_block_on_a_strong_head_is_not_tossed() {
    let mut task = load(include_str!("recorded/toss.txt"));
    let (mut solver, mut y) = (Solver::default(), Vec::new());
    solver.begin(&task.problem, &task.ties, &vec![[0; 3]; task.masses.len()]);
    let report = solver.solve(&mut task.problem, &task.masses, &mut y, &task.settings, None);
    let block = [0, 1, 2].map(|i| y[0][i] * task.masses[0]);
    println!("блок летит {block:.3?}, {report:?}");
    let verdict = judge(&task.problem, &task.masses, &y);
    assert!(report.solved && verdict.error() < 5e-4 + 4.0 * verdict.grain && outside(&task.problem) < 1e-6, "{verdict:?}");
    for (ours, exact) in block.into_iter().zip([-0.771, 0.0, -0.858]) {
        assert!((ours - exact).abs() < 0.04, "{block:?}");
    }
}
