// Disposable Linux core fixture for GoCoreChecks. Never run as a normal test.
package main

import "runtime"

type Box struct{ Number int }

func hold(ready chan bool, wait chan bool) {
	sample := []byte("Go D3 live memory")
	page := make([]byte, 513)
	page[0], page[256], page[512] = 'A', 'B', 'C'
	box := Box{41}
	ptr := &box
	array := [2]int{23, 42}
	table := map[string]int{"key": 17}
	var dynamic any = box
	ready <- true
	<-wait
	runtime.KeepAlive(sample)
	runtime.KeepAlive(page)
	runtime.KeepAlive(ptr)
	runtime.KeepAlive(array)
	runtime.KeepAlive(table)
	runtime.KeepAlive(dynamic)
}

func main() {
	ready := make(chan bool)
	go hold(ready, make(chan bool))
	<-ready
	panic("D5 isolated fixture")
}
