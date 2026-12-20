package proxy

import (
	"fmt"
	"testing"
	"time"
)

func TestBalancer_PrioritizesWorkingDomain(t *testing.T) {
	b := NewBalancer()

	// Cold start should pre-seed with CF domain when useCF is true
	domains := b.GetDomains(2, false, true)
	if len(domains) == 0 {
		t.Fatalf("expected non-empty domains list")
	}
	if domains[0] != "kws2.noskomnadzor.co.uk" {
		t.Errorf("expected first domain to be CF preseed, got %s", domains[0])
	}

	// Record success for another domain
	prev, switched := b.RecordSuccess(2, "kws2.cakeisalie.co.uk")
	if switched || prev != "" {
		t.Errorf("expected first success not to report failover, got prev=%q switched=%t", prev, switched)
	}
	domains = b.GetDomains(2, false, true)
	if domains[0] != "kws2.cakeisalie.co.uk" {
		t.Errorf("expected working domain kws2.cakeisalie.co.uk first, got %s", domains[0])
	}

	// Failover switch detection
	prev, switched = b.RecordSuccess(2, "kws2.fixtelega.co.uk")
	if !switched || prev != "kws2.cakeisalie.co.uk" {
		t.Errorf("expected failover from cakeisalie, got prev=%q switched=%t", prev, switched)
	}

	// Record direct failure
	b.RecordDirectFailure(2)
	b.mu.RLock()
	failedUntil := b.directFailed[2]
	b.mu.RUnlock()
	if time.Now().After(failedUntil) {
		t.Errorf("expected direct failure to be in the future")
	}

	// Verify direct domains are excluded when blocked
	for _, d := range b.GetDomains(2, false, true) {
		if IsDirectDomain(d) {
			t.Errorf("expected direct domain %s to be filtered out while blocked", d)
		}
	}
}

func TestBalancer_DomainCooldownAndFailover(t *testing.T) {
	b := NewBalancer()
	now := time.Unix(1700000000, 0)
	b.nowFn = func() time.Time { return now }

	b.RecordSuccess(2, "kws2.noskomnadzor.co.uk")
	b.RecordFailure(2, "kws2.noskomnadzor.co.uk")

	domains := b.GetDomains(2, false, true)
	if len(domains) == 0 {
		t.Fatal("expected fallback candidates after single domain failure")
	}
	for _, d := range domains {
		if d == "kws2.noskomnadzor.co.uk" {
			t.Fatalf("expected failed mirror to be excluded during cooldown, got %v", domains)
		}
	}

	// After cooldown expires, mirror becomes eligible again
	now = now.Add(domainCooldownDuration + time.Second)
	found := false
	for _, d := range b.GetDomains(2, false, true) {
		if d == "kws2.noskomnadzor.co.uk" {
			found = true
			break
		}
	}
	if !found {
		t.Fatal("expected cooled-down mirror to return after cooldown expires")
	}
}

func TestBalancer_AllCooledDownFallsBackToFullList(t *testing.T) {
	b := NewBalancer()
	for _, d := range b.GetDomains(2, false, false) {
		b.RecordFailure(2, d)
	}
	fallback := b.GetDomains(2, false, false)
	if len(fallback) == 0 {
		t.Fatal("expected non-empty fallback candidate list when every domain is cooled down")
	}
}

func TestBalancer_CooldownMapBounded(t *testing.T) {
	b := NewBalancer()
	for i := 0; i < maxDomainCooldowns+40; i++ {
		b.RecordFailure(2, fmt.Sprintf("kws2.mirror-%d.test", i))
	}
	b.mu.RLock()
	count := len(b.domainFailed)
	b.mu.RUnlock()
	if count > maxDomainCooldowns {
		t.Fatalf("domainFailed exceeded max capacity: %d > %d", count, maxDomainCooldowns)
	}
}
