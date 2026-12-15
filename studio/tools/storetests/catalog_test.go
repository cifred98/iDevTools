package appstore

import (
	"encoding/json"
	"testing"
)

func TestExplicitPrice(t *testing.T) {
	var res searchResult
	if err := json.Unmarshal([]byte(`{"results":[{"price":0},{"price":2.5},{},{"price":null}]}`), &res); err != nil {
		t.Fatal(err)
	}
	if len(res.Results) != 4 || res.Results[1].Price != 2.5 {
		t.Fatal(res)
	}
	for i, app := range res.Results {
		if app.ExplicitFree != (i == 0) {
			t.Fatal(i)
		}
	}
}
