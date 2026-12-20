package proxy

import (
	"fmt"
	"strings"
	"sync"
	"time"

	"tg-ws-proxy-core/pkg/proto"
)

const (
	directCooldownDuration = 10 * time.Minute
	domainCooldownDuration = 2 * time.Minute
	maxDomainCooldowns     = 256
)

// Balancer caches working domains for each DC and applies cooldowns to failing endpoints.
type Balancer struct {
	mu           sync.RWMutex
	working      map[int]string
	directFailed map[int]time.Time
	domainFailed map[string]time.Time
	nowFn        func() time.Time
}

// NewBalancer initializes a Balancer with bounded failure cooldown maps.
func NewBalancer() *Balancer {
	return &Balancer{
		working:      make(map[int]string),
		directFailed: make(map[int]time.Time),
		domainFailed: make(map[string]time.Time),
		nowFn:        time.Now,
	}
}

var globalBalancer = NewBalancer()

func (b *Balancer) now() time.Time {
	if b.nowFn != nil {
		return b.nowFn()
	}
	return time.Now()
}

func (b *Balancer) isCooledDownLocked(domain string, now time.Time) bool {
	if b.domainFailed == nil {
		return false
	}
	exp, exists := b.domainFailed[domain]
	return exists && now.Before(exp)
}

func (b *Balancer) pruneExpiredCooldownsLocked(now time.Time) {
	if len(b.domainFailed) < maxDomainCooldowns {
		return
	}
	for d, exp := range b.domainFailed {
		if !now.Before(exp) {
			delete(b.domainFailed, d)
		}
	}
	if len(b.domainFailed) >= maxDomainCooldowns {
		var oldestDomain string
		var oldestExp time.Time
		first := true
		for d, exp := range b.domainFailed {
			if first || exp.Before(oldestExp) {
				oldestDomain = d
				oldestExp = exp
				first = false
			}
		}
		if !first {
			delete(b.domainFailed, oldestDomain)
		}
	}
}

// GetDomains returns domain candidates for a DC with the last known working domain first.
// Domains currently in cooldown are skipped unless every candidate is in cooldown.
func (b *Balancer) GetDomains(dcID int, isMedia bool, useCF bool) []string {
	now := b.now()

	b.mu.RLock()
	workingDomain := b.working[dcID]
	failedUntil := b.directFailed[dcID]
	workingCooled := workingDomain != "" && b.isCooledDownLocked(workingDomain, now)

	targetDC := dcID
	if targetDC == 203 {
		targetDC = 2
	}

	var allCandidates []string
	var activeCandidates []string
	seen := make(map[string]bool)

	addCandidate := func(domain string) {
		if domain == "" || seen[domain] {
			return
		}
		seen[domain] = true
		allCandidates = append(allCandidates, domain)
		if !b.isCooledDownLocked(domain, now) {
			activeCandidates = append(activeCandidates, domain)
		}
	}

	// 1. Prioritize the last successfully used domain for this DC (or first healthy CF mirror on cold start).
	if (workingDomain == "" || workingCooled) && useCF {
		for _, base := range proto.GetCFDomains() {
			candidate := fmt.Sprintf("kws%d.%s", targetDC, base)
			if !b.isCooledDownLocked(candidate, now) {
				workingDomain = candidate
				workingCooled = false
				break
			}
		}
	}

	if workingDomain != "" && !workingCooled {
		addCandidate(workingDomain)
	}

	// 2. Direct domains (skipped while direct backoff is active).
	directBlocked := now.Before(failedUntil)
	directDomains := proto.WSDomains(dcID, isMedia)
	if !directBlocked {
		for _, d := range directDomains {
			addCandidate(d)
		}
	}

	// 3. Cloudflare fallback pool.
	if useCF {
		for _, base := range proto.GetCFDomains() {
			addCandidate(fmt.Sprintf("kws%d.%s", targetDC, base))
		}
	}
	b.mu.RUnlock()

	if len(activeCandidates) > 0 {
		return activeCandidates
	}
	if len(allCandidates) > 0 {
		return allCandidates
	}
	// If Cloudflare fallback is disabled and direct backoff emptied all candidates,
	// return direct domains as a last resort so recovery works without a 10m stall.
	return directDomains
}

// RecordSuccess marks domain as the primary active gateway for this DC and clears its cooldown.
// It returns the previous active domain and whether a failover switch occurred.
func (b *Balancer) RecordSuccess(dcID int, domain string) (prev string, switched bool) {
	b.mu.Lock()
	defer b.mu.Unlock()
	prev = b.working[dcID]
	b.working[dcID] = domain
	if b.domainFailed != nil {
		delete(b.domainFailed, domain)
	}
	return prev, prev != "" && prev != domain
}

// RecordFailure places domain on cooldown and clears it if it was pinned for this DC.
func (b *Balancer) RecordFailure(dcID int, domain string) {
	now := b.now()
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.domainFailed == nil {
		b.domainFailed = make(map[string]time.Time)
	}
	b.pruneExpiredCooldownsLocked(now)
	b.domainFailed[domain] = now.Add(domainCooldownDuration)
	if b.working[dcID] == domain {
		delete(b.working, dcID)
	}
	if IsDirectDomain(domain) {
		b.directFailed[dcID] = now.Add(directCooldownDuration)
	}
}

// RecordDirectFailure backs off direct web.telegram.org domains for 10 minutes.
func (b *Balancer) RecordDirectFailure(dcID int) {
	now := b.now()
	b.mu.Lock()
	defer b.mu.Unlock()
	b.directFailed[dcID] = now.Add(directCooldownDuration)
}

// IsDirectDomain returns true if domain is an official web.telegram.org domain.
func IsDirectDomain(domain string) bool {
	return strings.HasSuffix(domain, ".web.telegram.org")
}
