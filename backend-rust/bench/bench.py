import json, os, subprocess, sys, time, urllib.request
ROOT = '/home/user/deepwater'
OHA = '/root/.cargo/bin/oha'
SERVERS = {
  # JAVA_OPTS adds JVM flags and JAVA_JAR picks the jar, so tuned Java runs can be compared with the defaults.
  'java': (8092, 'deepwater_java', ['/usr/lib/jvm/java-25-openjdk-amd64/bin/java', *os.environ.get('JAVA_OPTS', '').split(), '-jar',
           os.environ.get('JAVA_JAR', 'backend/build/libs/backend-0.1.0-SNAPSHOT.jar')], 'jdbc:postgresql://localhost:5433/deepwater_java'),
  'go':   (8091, 'deepwater_go', ['/tmp/dw'], 'jdbc:postgresql://localhost:5433/deepwater_go'),
  'rust': (8093, 'deepwater_rust', ['backend-rust/target/release/deepwater'], 'postgres://localhost:5433/deepwater_rust'),
}
WARM, RUN, C = int(os.environ.get('WARM', 10)), int(os.environ.get('RUN', 20)), 32
def psql(db, sql):
    return subprocess.run(['psql', '-h', 'localhost', '-p', '5433', '-U', 'postgres', '-d', db, '-qAtc', sql],
        env={'PGPASSWORD': 'postgres', 'PATH': '/usr/bin:/bin'}, capture_output=True, text=True, check=True).stdout.strip()
def proc(pid, key):
    for line in open(f'/proc/{pid}/status'):
        if line.startswith(key): return int(line.split()[1]) // 1024  # MB
def cpu(pid):
    f = open(f'/proc/{pid}/stat').read().rsplit(')', 1)[1].split()
    return (int(f[11]) + int(f[12])) / os.sysconf('SC_CLK_TCK')
def oha(url, secs, extra, c=C):
    out = subprocess.run(['taskset', '-c', '3', OHA, '-z', f'{secs}s', '-c', str(c), '-w', '--no-tui', '--output-format', 'json', *extra, url],
        capture_output=True, text=True).stdout
    return json.loads(out)
def summary(r):
    s, p = r['summary'], r['latencyPercentiles']
    codes = r.get('statusCodeDistribution', {})
    return {'rps': round(s['requestsPerSec']), 'p50_ms': round(p['p50'] * 1000, 2), 'p99_ms': round(p['p99'] * 1000, 2),
            'ok': s['successRate'], 'codes': codes}
lang = sys.argv[1]
label = sys.argv[2] if len(sys.argv) > 2 else lang
port, db, cmd, url = SERVERS[lang]
subprocess.run(['pkill', '-f', cmd[-1]]); time.sleep(1)
env = dict(os.environ, DB_URL=url, DB_USER='postgres', DB_PASSWORD='postgres', PORT=str(port), HARBOR_COMPANY_JOBS_ENABLED='false',
           DEEPWATER_RESOURCES='backend/src/main/resources', DEEPWATER_WORKSPACE_ROLES='ai-workspace/roles.json')
env.pop('_JAVA_OPTIONS', None)
t0 = time.time()
p = subprocess.Popen(['taskset', '-c', '0,1', *cmd], cwd=ROOT, env=env, stdout=open(f'/tmp/bench-{lang}.log', 'w'), stderr=subprocess.STDOUT)
while True:
    try:
        urllib.request.urlopen(f'http://127.0.0.1:{port}/actuator/health', timeout=1); break
    except Exception: time.sleep(0.01)
res = {'lang': label, 'startup_s': round(time.time() - t0, 2)}
time.sleep(2)
res['idle_rss_mb'] = proc(p.pid, 'VmRSS')
# A fresh account with the same profile on every server.
email = f'bench{int(time.time())}@example.com'
body = json.dumps({'name': 'Bench', 'email': email, 'password': 'correct horse battery'}).encode()
req = urllib.request.Request(f'http://127.0.0.1:{port}/api/v1/auth/register', data=body, method='POST', headers={'content-type': 'application/json'})
token = json.loads(urllib.request.urlopen(req).read())['token']
psql(db, "insert into harbor_profiles (account_id, headline, skills, years_experience, languages, citizenship, target_countries, remote_preference) "
         f"select id, 'Senior Java Backend Engineer', 'Java,Spring,Kotlin,PostgreSQL,Docker,Kubernetes', 8, 'English,Polish', 'OTHER', 'DK,SE', 'ANY' from accounts where email='{email}'")
auth = ['-H', f'Authorization: Bearer {token}']
base = f'http://127.0.0.1:{port}'
cases = [
  ('health', base + '/actuator/health', [], 32),
  ('pricing', base + '/api/v1/pricing?language=da', [], 32),
  ('profile', base + '/api/v1/harbor/profile', auth, 32),
  ('jobs', base + '/api/v1/harbor/jobs', auth, 4),
  ('login', base + '/api/v1/auth/login', ['-m', 'POST', '-T', 'application/json', '-d', body.decode()], 4),
]
res['cold_jobs_15s'] = summary(oha(base + '/api/v1/harbor/jobs', 15, auth, 4))
for name, u, extra, c in cases:
    oha(u, WARM, extra, c)
    c0 = cpu(p.pid)
    r = oha(u, RUN, extra, c)
    used = cpu(p.pid) - c0
    s = summary(r)
    s['cpu_ms_per_1k_req'] = round(used * 1000 / max(1, r['summary']['requestsPerSec'] * RUN) * 1000, 1)
    s['rss_mb_after'] = proc(p.pid, 'VmRSS'); s['concurrency'] = c
    res[name] = s
    print(label, name, s, flush=True)
res['peak_rss_mb'] = proc(p.pid, 'VmHWM')
res['threads'] = proc(p.pid, 'Threads') if False else int(open(f'/proc/{p.pid}/status').read().split('Threads:')[1].split()[0])
p.terminate(); p.wait()
json.dump(res, open(f'/tmp/bench-{label}.json', 'w'), indent=1)
print(json.dumps(res))
