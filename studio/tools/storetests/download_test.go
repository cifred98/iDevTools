package main

import (
	"errors"
	a "github.com/majd/ipatool/v2/pkg/appstore"
	"testing"
)

type fakeStore struct {
	a.AppStore
	downloads, purchases int
	first, purchase      error
}

func (f *fakeStore) Download(a.DownloadInput) (a.DownloadOutput, error) {
	f.downloads++
	if f.downloads == 1 {
		return a.DownloadOutput{}, f.first
	}
	return a.DownloadOutput{}, nil
}
func (f *fakeStore) Purchase(a.PurchaseInput) error            { f.purchases++; return f.purchase }
func (f *fakeStore) AccountInfo() (a.AccountInfoOutput, error) { return a.AccountInfoOutput{}, nil }
func TestLicensePolicy(t *testing.T) {
	for _, c := range []struct {
		name                  string
		free                  bool
		price                 float64
		first, purchase, want error
		gets, buys            int
	}{
		{"free", true, 0, a.ErrLicenseRequired, nil, nil, 2, 1},
		{"owned", true, 0, nil, nil, nil, 1, 0},
		{"paid", false, 4, a.ErrLicenseRequired, nil, a.ErrLicenseRequired, 1, 0},
		{"unknown", false, 0, a.ErrLicenseRequired, nil, a.ErrLicenseRequired, 1, 0},
		{"terms", true, 0, a.ErrLicenseRequired, a.ErrTermsRequired, a.ErrTermsRequired, 1, 1},
		{"concurrent", true, 0, a.ErrLicenseRequired, a.ErrLicenseAlreadyExists, nil, 2, 1},
		{"expired", true, 0, a.ErrPasswordTokenExpired, nil, a.ErrPasswordTokenExpired, 1, 0},
	} {
		t.Run(c.name, func(t *testing.T) {
			f := &fakeStore{first: c.first, purchase: c.purchase}
			_, err := downloadLicensed(f, &a.Account{}, a.App{Price: c.price, ExplicitFree: c.free})
			if !errors.Is(err, c.want) || f.downloads != c.gets || f.purchases != c.buys {
				t.Fatal(err, f.downloads, f.purchases)
			}
		})
	}
}
