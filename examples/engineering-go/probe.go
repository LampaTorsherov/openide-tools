package main

// ProbeGreeter has two implementations, one with a pointer receiver.
type ProbeGreeter interface {
	Greet() string
}

type ProbeEnglish struct{}

func (ProbeEnglish) Greet() string { return "hello" }

type ProbePointer struct{}

func (*ProbePointer) Greet() string { return "hi" }

func ProbeSay(g ProbeGreeter) string { return g.Greet() }

func main() {
	value := ProbeSay(ProbeEnglish{})
	println(value)
	println(ProbeSay(&ProbePointer{}))
}

func ProbeSpacing() {

	println("spacing")

}
