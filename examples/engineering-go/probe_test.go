package main

import "testing"

func TestProbe(t *testing.T) {
	t.Run("value", func(t *testing.T) {
		if ProbeSay(ProbeEnglish{}) != "hello" {
			t.Fatal("unexpected result")
		}
	})
	t.Run("pointer", func(t *testing.T) {
		if ProbeSay(&ProbePointer{}) != "hi" {
			t.Fatal("unexpected result")
		}
	})
}

func BenchmarkProbe(b *testing.B) {
	for i := 0; i < b.N; i++ {
		_ = ProbeSay(ProbeEnglish{})
	}
}
