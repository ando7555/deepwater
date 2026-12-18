-- 1,200 extra postings, built from the 18 samples, the same in every database.
insert into harbor_jobs (id, source, title, company, country_code, location, remote, visa_signal, description, tags, url, posted_at, company_id)
select 'bench-' || g,
       'COMPANY',
       s.title || (array['', ' II', ' (Copenhagen)', ' - Payments', ' / Platform', ' Team Lead', ''])[1 + g % 7],
       'Company ' || (g % 40),
       (array['DK','SE','NO','DE','NL','CH','PL','IE'])[1 + g % 8],
       'City ' || (g % 13),
       g % 5 = 0,
       (array['OFFERED','UNKNOWN','NOT_OFFERED'])[1 + g % 3],
       s.description || case g % 4
         when 0 then E'\n\nOur interview process:\n1. Recruiter call (30 min)\n2. Technical interview: system design with two engineers\n3. Final interview with the hiring manager\n4. Offer'
         when 1 then E'\n\nThe hiring process includes a short phone screen, a take-home coding task and a final interview.'
         when 2 then E'\n\nDanish is required at B2 level. English is our working language for code.'
         else '' end,
       s.tags,
       'https://jobs.example.com/' || g,
       timestamptz '2026-12-01 12:00:00+00' - make_interval(mins => g),
       'co-' || (g % 40)
from generate_series(1, 1200) g
join (select row_number() over (order by id) - 1 as k, * from harbor_jobs where source = 'SAMPLE') s on s.k = g % 18
on conflict (id) do nothing;
