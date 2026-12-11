import json, re, random, urllib.request, sys
import json, re, random, urllib.request, sys
def call(port, method, path, token=None, body=None, raw=None, ctype='application/json'):
    data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
    req = urllib.request.Request(f'http://127.0.0.1:{port}{path}', data=data, method=method)
    if data is not None: req.add_header('Content-Type', ctype)
    if token: req.add_header('Authorization', 'Bearer ' + token)
    try:
        with urllib.request.urlopen(req) as r: return r.status, r.read().decode()
    except urllib.error.HTTPError as e: return e.code, e.read().decode()
UUID = re.compile(r'[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}')
TS = re.compile(r'\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(\.\d+)?Z')
def norm(s):
    s = UUID.sub('<id>', s.strip()); s = TS.sub('<ts>', s)
    s = re.sub(r'"token":"[^"]+"', '"token":"<t>"', s); s = re.sub(r'p\d+x@example.com', '<email>', s)
    return s
PORTS = {'java': 8092, 'go': 8091, 'rust': 8093}
n = random.randint(1000, 9999)
cases = [
 ('GET', '/actuator/health', None, False),
 ('GET', '/api/v1/pricing', None, False),
 ('GET', '/api/v1/pricing?language=DA', None, False),
 ('GET', '/api/v1/pricing?language=xx', None, False),
 ('POST', '/api/v1/auth/register', {"name":"","email":"x","password":"short"}, False),
 ('POST', '/api/v1/auth/register', None, False),
 ('POST', '/api/v1/auth/login', {"email":"nobody@example.com","password":"wrong password 1"}, False),
 ('GET', '/api/v1/harbor/profile', None, False),
 ('GET', '/api/v1/harbor/profile', None, True),
 ('GET', '/api/v1/harbor/jobs', None, True),
 ('GET', '/api/v1/harbor/jobs?country=DK,se&max=3', None, True),
 ('GET', '/api/v1/harbor/jobs?q=java%20spring&visa=OPEN_TO_ME', None, True),
 ('GET', '/api/v1/harbor/jobs?category=BACKEND&remote=REMOTE&offset=1', None, True),
 ('GET', '/api/v1/harbor/jobs?minScore=abc', None, True),
 ('GET', '/api/v1/harbor/jobs?language=NO_LOCAL_REQUIRED&source=SAMPLE', None, True),
]
toks, logins = {}, {}
for k, port in PORTS.items():
    email = f"p{n}{port}x@example.com"
    st, b = call(port, 'POST', '/api/v1/auth/register', body={"name":"Par","email":email,"password":"correct horse battery"})
    toks[k] = json.loads(b)['token']
    logins[k] = call(port, 'POST', '/api/v1/auth/login', body={"email":email.upper(),"password":"correct horse battery"})
    import subprocess
    db = {'java': 'deepwater_java', 'go': 'deepwater_go', 'rust': 'deepwater_rust'}[k]
    subprocess.run(['psql', '-h', 'localhost', '-p', '5433', '-U', 'postgres', '-d', db, '-qAtc',
        "insert into harbor_profiles (account_id, headline, skills, years_experience, languages, citizenship, target_countries, remote_preference) "
        "select id, 'Senior Java Backend Engineer', 'Java,Spring,Kotlin,PostgreSQL,Docker,Kubernetes', 8, 'English,Polish', 'OTHER', 'DK,SE', 'ANY' "
        "from accounts where email = lower('" + email + "')"], env={'PGPASSWORD': 'postgres', 'PATH': '/usr/bin:/bin'}, check=True)
res = {}
def show(label, outs):
    base = outs['java']
    ok = all(o == base for o in outs.values())
    print('SAME' if ok else 'DIFF', base[0], label)
    if not ok:
        for k, o in outs.items():
            if o != base:
                a, b = base[1], o[1]
                i = next((i for i in range(min(len(a), len(b))) if a[i] != b[i]), min(len(a), len(b)))
                print(f'   java: {a[max(0,i-120):i+120]}\n   {k}: {b[max(0,i-120):i+120]}')
    return ok
same = 0
same += show('login', {k: (v[0], norm(v[1])) for k, v in logins.items()})
for m, p, body, auth in cases:
    outs = {k: call(port, m, p, toks[k] if auth else None, body) for k, port in PORTS.items()}
    same += show(f'{m} {p}', {k: (s, norm(b)) for k, (s, b) in outs.items()})
print(same, 'of', len(cases) + 1, 'identical in all three')
