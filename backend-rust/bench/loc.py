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
 'Job match score': {'java': ['harbor/JobMatcher.java'], 'rust': ['harbor/matching.rs']},
 'Hiring steps reader': {'java': ['harbor/HiringProcess.java'], 'rust': ['harbor/hiring.rs']},
 'Skill catalog': {'java': ['harbor/SkillCatalog.java'], 'rust': ['harbor/skills.rs']},
 'Job families and language need': {'java': ['harbor/JobCategories.java'], 'rust': ['harbor/categories.rs']},
 'Countries and work permits': {'java': ['harbor/Countries.java', 'harbor/WorkPermitRules.java'], 'rust': ['harbor/countries.rs']},
 'Job search and filters': {'java': ['harbor/JobSearchService.java'], 'rust': ['harbor/search.rs']},
 'Pricing': {'java': ['pricing/PricingController.java'], 'rust': ['pricing.rs']},
 'Sign-in throttle': {'java': ['platform/LoginThrottle.java'], 'rust': None},
}
base = {'java': 'backend/src/main/java/com/deepwater/', 'rust': 'backend-rust/src/'}
tot = {'java': 0, 'rust': 0}
for g, files in groups.items():
    row = {}
    for lang in ('java', 'rust'):
        if files[lang] is None: row[lang] = None; continue
        row[lang] = sum(count(base[lang] + f, lang) for f in files[lang])
    if row['rust'] is None:
        src = open('backend-rust/src/platform.rs').read().split('/// Failed password sign-ins')[1]
        open('/tmp/thr.rs', 'w').write(src); row['rust'] = count('/tmp/thr.rs', 'rust')
    for l in tot: tot[l] += row[l]
    print(f"| {g} | {row['java']} | {row['rust']} |")
print(f"| **Total** | **{tot['java']}** | **{tot['rust']}** |")
