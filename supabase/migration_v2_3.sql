-- Run this once in Supabase SQL Editor after the initial SO schema.
-- Adds storage for importing aggregate guest statistics and permits
-- authenticated users to claim their own achievement rows.

alter table public.profiles
    add column if not exists legacy_stats jsonb not null default '{}'::jsonb;

drop policy if exists "Users can insert own achievements" on public.user_achievements;
create policy "Users can insert own achievements"
on public.user_achievements for insert
to authenticated
with check ((select auth.uid()) = user_id);

insert into public.achievements (id, title, description, reward_description)
values
('first_finish', 'Первый финиш', 'Заверши первую трассу.', 'Первое достижение.'),
('five_courses', 'Пять трасс', 'Заверши 5 трасс.', 'Опыт участника.'),
('fifty_points', 'Полсотни КП', 'Отметь 50 КП.', 'Опыт ориентирования.'),
('clean_run', 'Без штрафов', 'Заверши трассу без штрафов.', 'Точность.'),
('ten_points', 'Длинная дистанция', 'Пройди трассу с 10+ КП.', 'Выносливость.'),
('explorer', 'Исследователь', 'Отметь 100 КП суммарно.', 'Исследователь.'),
('ten_courses', 'Постоянство', 'Заверши 10 трасс.', 'Регулярный участник.'),
('hundred_points', 'Сотня КП', 'Отметь 100 КП.', 'Большой опыт.'),
('three_clean', 'Безупречная серия', 'Заверши 3 трассы без штрафов.', 'Серия точных прохождений.'),
('long_course', 'Марафонец', 'Пройди трассу с 20+ КП.', 'Длинная дистанция.'),
('early_bird', 'На старте', 'Заверши 3 трассы.', 'Активность.'),
('penalty_veteran', 'Штрафной эксперт', 'Получи суммарно 10 штрафных минут.', 'Опыт ошибок и уроков.')
on conflict (id) do nothing;
