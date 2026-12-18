//! What Harbor reads from a posting's own text, independent of who is searching: job family, local-language need,
//! catalog skills in the title and tags, catalog skills anywhere, and the hiring steps. About 150 regular
//! expressions per posting, so they are read once and kept until the posting changes (Java: JobFacts).

use std::{
    collections::{HashMap, HashSet},
    hash::{DefaultHasher, Hash, Hasher},
    sync::{Arc, Mutex},
};

use super::{Job, categories, hiring, skills};

pub struct JobFacts {
    pub category: &'static str,
    pub language_need: &'static str,
    pub local_language: Option<String>,
    pub title_skills: Vec<String>,
    pub text_skills: HashSet<String>,
    pub hiring_process: Option<hiring::HiringProcess>,
}

impl JobFacts {
    fn read(j: &Job) -> Self {
        let tags = j.tags.join(" ");
        let (language_need, local_language) = categories::language_need(&j.description);
        JobFacts {
            category: categories::category(&j.title, &j.tags),
            language_need,
            local_language,
            title_skills: skills::find(&format!("{}\n{}", j.title, tags)),
            text_skills: skills::find(&format!("{}\n{}\n{}", j.title, tags, j.description))
                .into_iter()
                .collect(),
            hiring_process: hiring::read(&j.description),
        }
    }
}

/// A fingerprint of every field the facts are read from, so a changed posting is read again.
fn fingerprint(j: &Job) -> u64 {
    let mut h = DefaultHasher::new();
    (&j.title, &j.tags, &j.description).hash(&mut h);
    h.finish()
}

#[derive(Default)]
pub struct FactsCache {
    read: Mutex<HashMap<String, (u64, Arc<JobFacts>)>>,
}

impl FactsCache {
    /// The facts for every posting, reading only new or changed postings; postings that left are forgotten.
    pub fn facts_for(&self, jobs: &[Job]) -> HashMap<String, Arc<JobFacts>> {
        let prints: Vec<u64> = jobs.iter().map(fingerprint).collect();
        let mut out = HashMap::with_capacity(jobs.len());
        let mut missing = Vec::new();
        {
            let cache = self.read.lock().unwrap();
            for (j, print) in jobs.iter().zip(&prints) {
                match cache.get(&j.id) {
                    Some((p, f)) if p == print => {
                        out.insert(j.id.clone(), f.clone());
                    }
                    _ => missing.push((j, *print)),
                }
            }
        }
        // Read outside the lock so other searches are not held up.
        let fresh: Vec<(String, u64, Arc<JobFacts>)> = missing
            .into_iter()
            .map(|(j, p)| (j.id.clone(), p, Arc::new(JobFacts::read(j))))
            .collect();
        let mut cache = self.read.lock().unwrap();
        for (id, p, f) in fresh {
            cache.insert(id.clone(), (p, f.clone()));
            out.insert(id, f);
        }
        if cache.len() > out.len() {
            cache.retain(|id, _| out.contains_key(id));
        }
        out
    }
}
