package emulator

import "testing"

func TestDelegateReset704(t *testing.T) {
	r := Runtime{classes: map[string]*Class{"IPAToolStoreDelegate": {}, "NSObject": {}}, callbacks: map[uint64]func(){1: func() {}}}
	r.ResetForReuse()
	if len(r.callbacks) != 0 || r.classes["IPAToolStoreDelegate"] != nil || r.classes["NSObject"] == nil {
		t.Fatal("stale delegate or unrelated class removed")
	}
}
