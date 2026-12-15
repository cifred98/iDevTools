package main

import (
	"context"
	"encoding/json"
	"errors"
	"github.com/majd/ipatool/v2/internal/sap/unicorn"
	a "github.com/majd/ipatool/v2/pkg/appstore"
	"github.com/majd/ipatool/v2/pkg/util/machine"
	"github.com/majd/ipatool/v2/pkg/util/operatingsystem"
	"net/http/cookiejar"
	"os"
	"sync"
)

type jar struct{ *cookiejar.Jar }

func (j jar) Save() error { return nil }

type memory struct{ sync.Map }

func (m *memory) Get(k string) ([]byte, error) {
	v, ok := m.Load(k)
	if !ok {
		return nil, os.ErrNotExist
	}
	return v.([]byte), nil
}
func (m *memory) Set(k string, b []byte) error {
	if k == "account" {
		var safe a.Account
		if err := json.Unmarshal(b, &safe); err != nil {
			return err
		}
		safe.Password = ""
		b, _ = json.Marshal(safe)
	}
	m.Store(k, b)
	return nil
}
func (m *memory) Remove(k string) error { m.Delete(k); return nil }

type device struct {
	machine.Machine
	id string
}

func (d device) MacAddress() (string, error) { return d.id, nil }

type request struct {
	Page                            int
	Op, Email, Password, Code, Term string
	ID                              int64
}
type result struct {
	Total  int     `json:"total,omitempty"`
	Status string  `json:"status"`
	Apps   []a.App `json:"apps,omitempty"`
}

func downloadLicensed(store a.AppStore, account *a.Account, app a.App) (a.DownloadOutput, error) {
	get := func() (a.DownloadOutput, error) {
		return store.Download(a.DownloadInput{Context: context.Background(), Account: *account, App: app, Platform: a.PlatformIPhone, ApplySinfs: true, OutputPath: "download.ipa"})
	}
	out, err := get()
	if !errors.Is(err, a.ErrLicenseRequired) || !app.ExplicitFree || app.Price != 0 {
		return out, err
	}
	err = store.Purchase(a.PurchaseInput{Account: *account, App: app, Platform: a.PlatformIPhone})
	if err != nil && !errors.Is(err, a.ErrLicenseAlreadyExists) {
		return out, err
	}
	info, err := store.AccountInfo()
	if err != nil {
		return out, err
	}
	*account = info.Account
	return get()
}

func main() {
	sys := operatingsystem.New()
	cookies, _ := cookiejar.New(nil)
	store := a.NewAppStore(a.Args{CookieJar: jar{cookies}, OperatingSystem: sys, Keychain: &memory{}, Machine: device{machine.New(machine.Args{OS: sys}), os.Getenv("STORE_ID")}})
	in, out := json.NewDecoder(os.Stdin), json.NewEncoder(os.Stdout)
	var account a.Account
	for {
		var r request
		if in.Decode(&r) != nil {
			return
		}
		answer := result{Status: "ok"}
		var err error
		switch r.Op {
		case "check":
			engine, e := unicorn.New(context.Background())
			if e != nil {
				answer.Status = "runtime"
				break
			}
			engine.Close()
			_, err = store.Bag(a.BagInput{})
		case "login":
			var login a.LoginOutput
			login, err = store.Login(a.LoginInput{Email: r.Email, Password: r.Password, AuthCode: r.Code})
			if err == nil {
				account = login.Account
				account.Password = ""
			}
		case "search":
			if account.PasswordToken == "" {
				answer.Status = "expired"
				break
			}
			if r.Term == "" {
				var list a.OwnedAppsOutput
				list, err = store.OwnedApps(a.OwnedAppsInput{Account: account, Page: r.Page, Limit: 50, Platform: a.PlatformIPhone})
				answer.Total = list.TotalCount
				answer.Apps = list.Results
			} else {
				var list a.SearchOutput
				list, err = store.Search(a.SearchInput{Account: account, Term: r.Term, Limit: 25, Platform: a.PlatformIPhone})
				answer.Apps = list.Results
			}
		case "download":
			if account.PasswordToken == "" {
				answer.Status = "expired"
				break
			}
			item, e := store.Lookup(a.LookupInput{Account: account, AppID: r.ID, Platform: a.PlatformIPhone})
			if e != nil {
				err = e
				break
			}
			if item.App.ID != r.ID {
				answer.Status = "missing"
				break
			}
			var download a.DownloadOutput
			download, err = downloadLicensed(store, &account, item.App)
			if err == nil && !download.SinfsApplied && len(download.Sinfs) > 0 {
				err = store.ReplicateSinf(a.ReplicateSinfInput{Sinfs: download.Sinfs, PackagePath: download.DestinationPath})
			}
		default:
			return
		}
		if err != nil {
			switch {
			case errors.Is(err, a.ErrAuthCodeRequired), errors.Is(err, a.ErrInvalidAuthCode):
				answer.Status = "code"
			case errors.Is(err, a.ErrInvalidCredentials):
				answer.Status = "credentials"
			case errors.Is(err, a.ErrPasswordTokenExpired):
				answer.Status = "expired"
			case errors.Is(err, a.ErrTermsRequired):
				answer.Status = "terms"
			case errors.Is(err, a.ErrSubscriptionRequired):
				answer.Status = "subscription"
			case errors.Is(err, a.ErrLicenseRequired):
				answer.Status = "license"
			default:
				answer.Status = "failed"
			}
		}
		if out.Encode(answer) != nil {
			return
		}
	}
}
