package main

type Greeter interface { Greet() }
type English struct{}
func (English) Greet() {}
