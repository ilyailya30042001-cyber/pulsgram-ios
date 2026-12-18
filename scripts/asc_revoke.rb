# Revokes the certificate made by asc_signing.rb (its id is in <dir>/certificate_id). Usage: ruby asc_revoke.rb <dir>
require "spaceship"
id_file = File.join(ARGV.fetch(0), "certificate_id")
exit 0 unless File.exist?(id_file)
Spaceship::ConnectAPI.token = Spaceship::ConnectAPI::Token.create(
  key_id: ENV.fetch("ASC_KEY_ID"), issuer_id: ENV.fetch("ASC_ISSUER_ID"),
  filepath: ENV.fetch("ASC_KEY_PATH"), in_house: false
)
id = File.read(id_file).strip
Spaceship::ConnectAPI::Certificate.get(certificate_id: id).delete!
puts "Revoked certificate #{id}"
