package main

import "fmt"

type Greeter interface {
	Greet() string
}

type English struct{}

func (English) Greet() string {
	return "hello"
}

func Say(g Greeter) {
	fmt.Println(g.Greet())
}

func main() {
	var g Greeter = English{}
	Say(g)
	Say(g)
}
