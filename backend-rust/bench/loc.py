import re, sys
def count(path, lang):
    src = open(path).read()
    if lang == 'rust':  # leave out unit tests
        src = src.split('#[cfg(test)]')[0]
    code = 0; in_block = False
    for line in src.splitlines():
        s = line.strip()
        if in_block:
            if '*/' in s: in_block = False
            continue
        if not s or s.startswith('//'): continue
        if s.startswith('/*'):
            if '*/' not in s: in_block = True
            continue
        if lang == 'java' and s.startswith('*'): continue
        if lang == 'java' and s.startswith('import ') or s.startswith('package '): continue
        if lang == 'go' and (s.startswith('import') or re.match(r'^"[\w/.-]+"$', s) or s == ')' and False): pass
        if lang == 'rust' and s.startswith('use ') : continue
        code += 1
    return code
groups = {
 'Job match score': {'java': ['harbor/JobMatcher.java'], 'go': ['harbor/match.go'], 'rust': ['harbor/matching.rs']},
 'Hiring steps reader': {'java': ['harbor/HiringProcess.java'], 'go': ['harbor/hiring.go'], 'rust': ['harbor/hiring.rs']},
 'Skill catalog': {'java': ['harbor/SkillCatalog.java'], 'go': ['harbor/skills.go'], 'rust': ['harbor/skills.rs']},
 'Job families and language need': {'java': ['harbor/JobCategories.java'], 'go': ['harbor/categories.go'], 'rust': ['harbor/categories.rs']},
 'Countries and work permits': {'java': ['harbor/Countries.java', 'harbor/WorkPermitRules.java'], 'go': ['harbor/countries.go'], 'rust': ['harbor/countries.rs']},
 'Job search and filters': {'java': ['harbor/JobSearchService.java'], 'go': ['harbor/search.go'], 'rust': ['harbor/search.rs']},
 'Pricing': {'java': ['pricing/PricingController.java'], 'go': ['pricing/pricing.go'], 'rust': ['pricing.rs']},
 'Sign-in throttle': {'java': ['platform/LoginThrottle.java'], 'go': ['platform/throttle.go'], 'rust': None},
}
base = {'java': 'backend/src/main/java/com/deepwater/', 'go': 'backend-go/internal/', 'rust': 'backend-rust/src/'}
tot = {'java': 0, 'go': 0, 'rust': 0}
for g, files in groups.items():
    row = {}
    for lang in ('java', 'go', 'rust'):
        if files[lang] is None: row[lang] = None; continue
        row[lang] = sum(count(base[lang] + f, lang) for f in files[lang])
    if row['rust'] is None:
        src = open('backend-rust/src/platform.rs').read().split('/// Failed password sign-ins')[1]
        open('/tmp/thr.rs', 'w').write(src); row['rust'] = count('/tmp/thr.rs', 'rust')
    for l in tot: tot[l] += row[l]
    print(f"| {g} | {row['java']} | {row['go']} | {row['rust']} |")
print(f"| **Total** | **{tot['java']}** | **{tot['go']}** | **{tot['rust']}** |")
