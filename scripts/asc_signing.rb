# Creates a short-lived Apple Distribution certificate and an App Store profile for the app through the
# App Store Connect API, and writes them into a codesigning directory in the layout Make.py expects:
#   <out>/certs/Distribution.p12 (empty password), <out>/profiles/Telegram.mobileprovision
# The certificate id is written to <out>/certificate_id so that the workflow can revoke it after the upload:
# builds already uploaded to TestFlight stay installable after that, and no private key outlives the run.
#
# Env: ASC_KEY_ID, ASC_ISSUER_ID, ASC_KEY_PATH, BUNDLE_ID, APPLE_TEAM_ID. Usage: ruby asc_signing.rb <out>
require "spaceship"
require "openssl"
require "base64"
require "fileutils"

out = ARGV.fetch(0)
FileUtils.mkdir_p(["#{out}/certs", "#{out}/profiles"])
bundle_id = ENV.fetch("BUNDLE_ID")
group_id = "group.#{bundle_id}"

token = Spaceship::ConnectAPI::Token.create(
  key_id: ENV.fetch("ASC_KEY_ID"), issuer_id: ENV.fetch("ASC_ISSUER_ID"),
  filepath: ENV.fetch("ASC_KEY_PATH"), in_house: false
)
Spaceship::ConnectAPI.token = token

def fail!(msg)
  puts "::error::#{msg}"
  exit 1
end

# 1. App ID (registered by the owner once, with Push Notifications and the app group; see README)
bid = Spaceship::ConnectAPI::BundleId.find(bundle_id)
if bid.nil?
  bid = Spaceship::ConnectAPI::BundleId.create(name: "Pulsgram", identifier: bundle_id, platform: "IOS")
  puts "Registered App ID #{bundle_id}"
end
caps = bid.get_capabilities.map(&:capability_type)
%w[PUSH_NOTIFICATIONS APP_GROUPS].each do |c|
  next if caps.include?(c)
  bid.create_capability(c)
  puts "Enabled #{c} on #{bundle_id}"
end

# 2. Certificate: new key + CSR each run
key = OpenSSL::PKey::RSA.new(2048)
csr = OpenSSL::X509::Request.new
csr.version = 0
csr.subject = OpenSSL::X509::Name.parse("/CN=Pulsgram CI")
csr.public_key = key.public_key
csr.sign(key, OpenSSL::Digest::SHA256.new)
begin
  cert = Spaceship::ConnectAPI::Certificate.create(
    certificate_type: Spaceship::ConnectAPI::Certificate::CertificateType::DISTRIBUTION, csr_content: csr.to_pem
  )
rescue => e
  fail!("Apple refused a new distribution certificate (#{e.message}). The account may already have the maximum " \
        "number of distribution certificates: revoke an unused one at developer.apple.com -> Certificates.")
end
File.write("#{out}/certificate_id", cert.id)
x509 = OpenSSL::X509::Certificate.new(Base64.decode64(cert.certificate_content))
p12 = OpenSSL::PKCS12.create("", "Pulsgram CI", key, x509)
File.binwrite("#{out}/certs/Distribution.p12", p12.to_der)
puts "Created certificate #{cert.id} (#{x509.subject})"

# 3. App Store profile for the app (named per run, old CI profiles removed)
Spaceship::ConnectAPI::Profile.all.each do |p|
  p.delete! if p.name.start_with?("Pulsgram CI") && p.bundle_id&.identifier == bundle_id
rescue StandardError
  nil
end
profile = Spaceship::ConnectAPI::Profile.create(
  name: "Pulsgram CI #{Time.now.utc.strftime('%Y%m%d%H%M%S')}",
  profile_type: Spaceship::ConnectAPI::Profile::ProfileType::IOS_APP_STORE,
  bundle_id_id: bid.id, certificate_ids: [cert.id]
)
data = Base64.decode64(profile.profile_content)
File.binwrite("#{out}/profiles/Telegram.mobileprovision", data)

# the app's entitlements ask for the app group: the profile must carry it, or signing fails much later
plist = `security cms -D -i "#{out}/profiles/Telegram.mobileprovision"`
unless plist.include?(group_id)
  fail!("The App ID #{bundle_id} is not linked to the App Group #{group_id}. Once: developer.apple.com -> " \
        "Identifiers -> App Groups -> + #{group_id}; then Identifiers -> #{bundle_id} -> App Groups -> Configure -> " \
        "tick it -> Save. Then run the build again.")
end
puts "Profile #{profile.name} ok (app group, push)"
