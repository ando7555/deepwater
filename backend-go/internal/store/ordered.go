package store

import (
	"bytes"
	"encoding/json"
)

// Ordered is a JSON object that keeps keys in insertion order (Java: LinkedHashMap). Go maps have no order.
type Ordered struct {
	keys   []string
	values map[string]any
}

// Set adds or replaces a key.
func (o *Ordered) Set(key string, value any) *Ordered {
	if o.values == nil {
		o.values = map[string]any{}
	}
	if _, ok := o.values[key]; !ok {
		o.keys = append(o.keys, key)
	}
	o.values[key] = value
	return o
}

// Get returns the value of a key.
func (o *Ordered) Get(key string) any { return o.values[key] }

// MarshalJSON writes the keys in order.
func (o *Ordered) MarshalJSON() ([]byte, error) {
	var b bytes.Buffer
	b.WriteByte('{')
	for i, k := range o.keys {
		if i > 0 {
			b.WriteByte(',')
		}
		kb, _ := Marshal(k)
		b.Write(kb)
		b.WriteByte(':')
		vb, err := Marshal(o.values[k])
		if err != nil {
			return nil, err
		}
		b.Write(vb)
	}
	b.WriteByte('}')
	return b.Bytes(), nil
}

// Marshal is json.Marshal without HTML escaping, so "&" stays "&" as in Jackson's output (Go writes &).
func Marshal(v any) ([]byte, error) {
	var b bytes.Buffer
	enc := json.NewEncoder(&b)
	enc.SetEscapeHTML(false)
	if err := enc.Encode(v); err != nil {
		return nil, err
	}
	return bytes.TrimSuffix(b.Bytes(), []byte("\n")), nil
}
